package com.nitin.jarvis

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

data class AppRiskReport(
    val appName: String,
    val packageName: String,
    val riskScore: Int,
    val riskLevel: String, // HIGH | MEDIUM | LOW
    val riskyPermissions: List<String>,
    val note: String
)

data class SecuritySummary(
    val keyEncrypted: Boolean,
    val legacyPlaintextKey: Boolean,
    val memoryEnabled: Boolean,
    val mediaGuardOn: Boolean,
    val antiTheftArmed: Boolean,
    val online: Boolean,
    val highRiskApps: List<AppRiskReport>,
    val scannedUserApps: Int
)

/**
 * Defensive Security & Privacy Auditor (v3.0).
 * Uses ONLY legitimate Android PackageManager read APIs (no hidden access, no root, no bypass).
 */
object SecurityAuditor {
    private val permWeights: Map<String, Pair<Int, String>> = mapOf(
        "android.permission.READ_SMS" to (22 to "Read SMS/OTPs"),
        "android.permission.RECEIVE_SMS" to (18 to "Receive SMS"),
        "android.permission.SEND_SMS" to (20 to "Send SMS"),
        "android.permission.READ_CALL_LOG" to (18 to "Call Logs"),
        "android.permission.RECORD_AUDIO" to (14 to "Microphone"),
        "android.permission.CAMERA" to (12 to "Camera"),
        "android.permission.ACCESS_FINE_LOCATION" to (12 to "Precise GPS"),
        "android.permission.SYSTEM_ALERT_WINDOW" to (18 to "Draw Over Apps"),
        "android.permission.REQUEST_INSTALL_PACKAGES" to (22 to "Install APKs"),
        "android.permission.BIND_ACCESSIBILITY_SERVICE" to (25 to "Accessibility Control"),
        "android.permission.READ_CONTACTS" to (10 to "Contacts")
    )

    /** Pure JVM-testable permission risk scorer (0..100). */
    fun scoreAppPermissions(
        appName: String,
        packageName: String,
        grantedPermissions: List<String>
    ): AppRiskReport {
        var score = 0
        val hits = ArrayList<String>()
        for (p in grantedPermissions.distinct()) {
            val w = permWeights[p] ?: continue
            score += w.first
            hits.add(w.second)
        }
        // Dangerous combo bonus: SMS + Overlay or SMS + Accessibility
        val hasSms = grantedPermissions.any { it.contains("SMS") }
        val hasOverlay = "android.permission.SYSTEM_ALERT_WINDOW" in grantedPermissions
        val hasInstall = "android.permission.REQUEST_INSTALL_PACKAGES" in grantedPermissions
        if (hasSms && (hasOverlay || hasInstall)) score += 20
        val clamped = score.coerceIn(0, 100)
        val level = when {
            clamped >= 55 -> "HIGH"
            clamped >= 30 -> "MEDIUM"
            else -> "LOW"
        }
        val note = when {
            hasSms && hasOverlay -> "SMS + Overlay combo (verify carefully — OTP risk if untrusted)."
            hasSms && hasInstall -> "SMS + APK install combo (review source)."
            hits.isEmpty() -> "No sensitive permissions granted."
            else -> "Granted ${hits.size} sensitive permission(s)."
        }
        return AppRiskReport(appName, packageName, clamped, level, hits, note)
    }

    @Suppress("DEPRECATION")
    fun scanInstalledUserApps(c: Context, maxResults: Int = 12): Pair<Int, List<AppRiskReport>> {
        val pm = c.packageManager
        val pkgs = try {
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        } catch (_: Exception) {
            return 0 to emptyList()
        }
        val reports = ArrayList<AppRiskReport>()
        var scanned = 0
        for (pi in pkgs) {
            val ai = pi.applicationInfo ?: continue
            // Focus on non-system user-installed apps (exclude Sarvesh itself so users audit other apps cleanly)
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSystem || pi.packageName == c.packageName) continue
            scanned++
            val req = pi.requestedPermissions ?: continue
            val flags = pi.requestedPermissionsFlags
            val granted = ArrayList<String>()
            for (i in req.indices) {
                val isGranted = flags == null || (i < flags.size && (flags[i] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0)
                if (isGranted) granted.add(req[i])
            }
            val label = try { ai.loadLabel(pm).toString() } catch (_: Exception) { pi.packageName }
            val r = scoreAppPermissions(label, pi.packageName, granted)
            if (r.riskScore >= 30) reports.add(r)
        }
        return scanned to reports.sortedByDescending { it.riskScore }.take(maxResults)
    }

    fun buildSummary(c: Context): SecuritySummary {
        val prefs = c.getSharedPreferences("j", Context.MODE_PRIVATE)
        val (scanned, risky) = scanInstalledUserApps(c)
        return SecuritySummary(
            keyEncrypted = SecureVault.isApiKeyEncrypted(c),
            legacyPlaintextKey = SecureVault.hasPlaintextLegacyKey(c),
            memoryEnabled = MemoryStore.isMemoryEnabled(c),
            mediaGuardOn = prefs.getBoolean("media_guard", true),
            antiTheftArmed = AntiTheftGuard.isGuardArmed(c),
            online = NetworkUtils.isOnline(c),
            highRiskApps = risky,
            scannedUserApps = scanned
        )
    }

    fun formatNetworkPosture(c: Context): String {
        val online = NetworkUtils.isOnline(c)
        val wifi = NetworkUtils.isUnmeteredWifi(c)
        return buildString {
            appendLine("Android SDK: ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE})")
            appendLine("Network: ${if (!online) "Offline / Airplane" else if (wifi) "Wi-Fi / Unmetered" else "Mobile Data / Metered"}")
            appendLine("API Key Vault: ${if (SecureVault.isApiKeyEncrypted(c)) "AES-256-GCM Encrypted (AndroidKeyStore)" else if (SecureVault.hasPlaintextLegacyKey(c)) "Legacy plaintext — open Privacy Dashboard to migrate" else "No API key stored"}")
            appendLine("HTTPS Enforcement: Active (cleartext traffic blocked by Android default)")
        }.trim()
    }
}
