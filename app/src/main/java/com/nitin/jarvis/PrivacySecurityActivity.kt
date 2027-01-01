package com.nitin.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Defensive Cybersecurity & Privacy Dashboard (v3.0, Futuristic Dark UI).
 * Real AndroidKeyStore AES-256-GCM vault status + real PackageManager permission scanner + legal labs info.
 */
class PrivacySecurityActivity : Activity() {
    private lateinit var vaultTv: TextView
    private lateinit var netTv: TextView
    private lateinit var appsBox: LinearLayout
    private lateinit var scanStatusTv: TextView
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

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF101725.toInt()); setPadding(dp(12), dp(12), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@PrivacySecurityActivity, 0xFF1B253A.toInt(), 18)
            addView(UiTheme.iconView(this@PrivacySecurityActivity, R.drawable.ic_back, 0xFF34D399.toInt(), 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Cybersecurity & Privacy Hub"; textSize = 16.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); tc.addView(this) }
        TextView(this).apply { text = "Defensive audit • AES-256-GCM Vault • Legal APIs only"; textSize = 10.5f; setTextColor(0xFF34D399.toInt()); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(top)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(28)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun card(title: String, sub: String): LinearLayout {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = UiTheme.round(this@PrivacySecurityActivity, 0xFF101725.toInt(), 18, 0xFF23304A.toInt(), 1)
                setPadding(dp(13), dp(12), dp(13), dp(12))
            }
            TextView(this).apply { text = title; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE); c.addView(this) }
            TextView(this).apply { text = sub; textSize = 10.5f; setTextColor(0xFF94A3B8.toInt()); c.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
            body.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            return c
        }
        fun btn(lbl: String, bg: Int, fn: () -> Unit) = Button(this).apply {
            text = lbl; isAllCaps = false; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
            background = UiTheme.round(this@PrivacySecurityActivity, bg, 11)
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { fn() }
        }

        // 1. Encrypted Key Vault
        val cVault = card("Encrypted API Key Vault", "Hardware-backed AndroidKeyStore AES-256-GCM")
        vaultTv = TextView(this).apply { textSize = 12f; setTextColor(0xFFE2E8F0.toInt()); cVault.addView(this) }
        val vRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        vRow.addView(btn("Migrate / Encrypt", 0xFF059669.toInt()) {
            val existing = SecureVault.getApiKey(this)
            if (existing.isBlank()) Toast.makeText(this, "Koi API key saved nahi hai.", Toast.LENGTH_SHORT).show()
            else {
                val ok = SecureVault.saveApiKey(this, existing)
                Toast.makeText(this, if (ok) "API key AES-256-GCM se encrypt ho gayi!" else "Encryption fail hui.", Toast.LENGTH_LONG).show()
            }
            refreshPosture()
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(4) })
        vRow.addView(btn("Wipe API Key", 0xFFBE123C.toInt()) {
            AlertDialog.Builder(this)
                .setTitle("API key delete karein?")
                .setMessage("Encrypted vault aur legacy storage se API key hata di jayegi.")
                .setPositiveButton("Wipe") { _, _ -> SecureVault.wipeApiKey(this); refreshPosture() }
                .setNegativeButton("Cancel", null).show()
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(4) })
        cVault.addView(vRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // 2. Network & Privacy Posture
        val cNet = card("Network & Device Security Posture", "Real runtime checks (no root / no bypass)")
        netTv = TextView(this).apply { textSize = 12f; typeface = Typeface.MONOSPACE; setTextColor(0xFF67E8F9.toInt()); cNet.addView(this) }
        val pRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pRow.addView(btn("Anti-Theft Guard", 0xFF7F1D1D.toInt()) {
            startActivity(Intent(this, SecurityGuardActivity::class.java))
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(4) })
        pRow.addView(btn("Memory Privacy", 0xFF0E7490.toInt()) {
            startActivity(Intent(this, MemoryDashboardActivity::class.java))
        }, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(4) })
        cNet.addView(pRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // 3. Installed User App Permission Auditor
        val cScan = card("App Permission Risk Scanner", "SMS, Overlay, APK-Install, Mic, Camera, GPS combos check karta hai")
        scanStatusTv = TextView(this).apply { text = "Tap 'Scan Installed Apps' to audit permissions."; textSize = 11.5f; setTextColor(0xFF94A3B8.toInt()); cScan.addView(this) }
        cScan.addView(btn("Scan Installed Apps", 0xFF2563EB.toInt()) { runPermissionScan() }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(8); bottomMargin = dp(6) })
        appsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; cScan.addView(this) }

        // 4. Legal Cybersecurity Learning Lab
        val cLab = card("Safe Cybersecurity Learning", "Sirf authorized labs par practice karein")
        TextView(this).apply {
            text = "• OWASP Mobile / Web Top 10\n• TryHackMe (guided defensive & CTF rooms)\n• HackTheBox (legal pentest labs)\n• DVWA (local vulnerable test web app)\n\nUnauthorized hacking, spyware ya credential theft strictly blocked hai."
            textSize = 11.5f; setTextColor(0xFFCBD5E1.toInt()); cLab.addView(this)
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)
        refreshPosture()
    }

    private fun refreshPosture() {
        val enc = SecureVault.isApiKeyEncrypted(this)
        val leg = SecureVault.hasPlaintextLegacyKey(this)
        val hasAny = SecureVault.getApiKey(this).isNotBlank()
        vaultTv.text = when {
            enc -> "Status: ENCRYPTED (AES-256-GCM via AndroidKeyStore)\nPlaintext copy removed: YES"
            leg -> "Status: LEGACY PLAINTEXT detected — tap 'Migrate / Encrypt'!"
            hasAny -> "Status: Key stored (tap Migrate to verify encryption)"
            else -> "Status: No API key stored (100% offline/local ready)."
        }
        netTv.text = SecurityAuditor.formatNetworkPosture(this) +
            "\nMemory Context: ${if (MemoryStore.isMemoryEnabled(this)) "ON" else "OFF"}" +
            "\nReel Audio Guard: ${if (getSharedPreferences("j", MODE_PRIVATE).getBoolean("media_guard", true)) "ON" else "OFF"}" +
            "\nAnti-Theft Guard: ${if (AntiTheftGuard.isGuardArmed(this)) "ARMED" else "OFF"}"
    }

    private fun runPermissionScan() {
        scanStatusTv.text = "Scanning user-installed apps via PackageManager…"
        appsBox.removeAllViews()
        Thread {
            val (total, risky) = SecurityAuditor.scanInstalledUserApps(this)
            runOnUiThread {
                scanStatusTv.text = "Scanned $total user app(s) • Flagged ${risky.size} app(s) with MEDIUM/HIGH sensitive combos."
                if (risky.isEmpty()) {
                    TextView(this).apply {
                        text = "Clean! Koi risky permission combination nahi mila."
                        textSize = 12f; setTextColor(0xFF34D399.toInt()); appsBox.addView(this)
                    }
                    return@runOnUiThread
                }
                for (r in risky) {
                    val fg = if (r.riskLevel == "HIGH") 0xFFFB7185.toInt() else 0xFFFBBF24.toInt()
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = UiTheme.round(this@PrivacySecurityActivity, 0xFF0A0F1A.toInt(), 12, 0xFF23304A.toInt(), 1)
                        setPadding(dp(11), dp(9), dp(11), dp(9))
                        setOnClickListener {
                            try {
                                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${r.packageName}")))
                            } catch (_: Exception) {}
                        }
                    }
                    TextView(this).apply { text = "${r.appName}  [${r.riskLevel} • ${r.riskScore}/100]"; textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(fg); row.addView(this) }
                    TextView(this).apply { text = r.riskyPermissions.joinToString(", "); textSize = 10.5f; setTextColor(0xFFE2E8F0.toInt()); row.addView(this) }
                    TextView(this).apply { text = "${r.note} (tap to inspect)"; textSize = 10f; setTextColor(0xFF94A3B8.toInt()); row.addView(this) }
                    appsBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                }
            }
        }.start()
    }
}
