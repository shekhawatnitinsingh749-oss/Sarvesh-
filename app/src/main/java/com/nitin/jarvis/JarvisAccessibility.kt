package com.nitin.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

data class ForegroundSnapshot(val pkg: String, val text: String)

class JarvisAccessibility : AccessibilityService() {
    companion object {
        @Volatile var inst: JarvisAccessibility? = null

        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private val SEND_VIEW_IDS = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send"
        )
        private val SEND_LABELS = setOf("send", "send message", "भेजें", "सेंड", "submit", "send prompt")

        fun isBlockedSensitiveClick(label: String): Boolean {
            val l = label.lowercase(java.util.Locale.ROOT).trim()
            val blocked = listOf(
                "pay now", "pay ", "make payment", "send money", "upi", "transfer", "place order",
                "buy now", "purchase", "confirm payment", "checkout", "delete account", "remove account",
                "factory reset", "erase all", "format", "uninstall", "wipe data", "भुगतान", "पैसे भेजें", "खाता हटा"
            )
            return blocked.any { l.contains(it) } || l == "pay" || l == "buy"
        }

        fun isEnabledInSettings(c: Context): Boolean {
            return try {
                val enabled = Settings.Secure.getString(
                    c.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val target = ComponentName(c, JarvisAccessibility::class.java).flattenToString()
                val shortTarget = ComponentName(c, JarvisAccessibility::class.java).flattenToShortString()
                enabled.split(':').any { it.equals(target, true) || it.equals(shortTarget, true) }
            } catch (_: Exception) {
                inst != null
            }
        }
    }

    override fun onServiceConnected() { inst = this }
    override fun onDestroy() { inst = null; super.onDestroy() }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun notifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun screenshot(): Boolean = if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
    fun lock(): Boolean = if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false

    private fun clickSelfOrParent(n0: AccessibilityNodeInfo?): Boolean {
        var n = n0
        var depth = 0
        while (n != null && depth < 5) {
            if (n.isClickable && n.isEnabled) {
                return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            n = n.parent
            depth++
        }
        return false
    }

    fun clickWhatsAppSend(): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString() ?: ""
        if (pkg !in WHATSAPP_PACKAGES) return false

        for (id in SEND_VIEW_IDS) {
            val nodes = try { root.findAccessibilityNodeInfosByViewId(id) } catch (_: Exception) { emptyList() }
            for (node in nodes) {
                val cd = node.contentDescription?.toString()?.lowercase()?.trim() ?: ""
                if (cd.contains("voice") || cd.contains("audio") || cd.contains("वॉयस") || cd.contains("ऑडियो")) continue
                if (clickSelfOrParent(node)) return true
            }
        }

        fun findSend(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            val id = n.viewIdResourceName?.lowercase() ?: ""
            if (id.contains("voice_note") || id.contains("mic")) return null
            val cd = n.contentDescription?.toString()?.lowercase()?.trim() ?: ""
            val txt = n.text?.toString()?.lowercase()?.trim() ?: ""
            if (cd in SEND_LABELS || txt in SEND_LABELS) return n
            for (i in 0 until n.childCount) {
                findSend(n.getChild(i))?.let { return it }
            }
            return null
        }

        return clickSelfOrParent(findSend(root))
    }

    // Finds the active editable field inside an app (Claude, ChatGPT, Gemini, etc.) and enters text cleanly
    fun enterTextInPackage(targetPkgs: Set<String>, text: String, autoClickSend: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString() ?: ""
        if (targetPkgs.isNotEmpty() && pkg !in targetPkgs) return false

        var inputNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (inputNode == null || !inputNode.isEditable) {
            fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isEditable && n.isEnabled && n.isVisibleToUser) return n
                for (i in 0 until n.childCount) {
                    findEditable(n.getChild(i))?.let { return it }
                }
                return null
            }
            inputNode = findEditable(root)
        }
        val target = inputNode ?: return false

        // Always copy to clipboard first so paste fallback works even in Compose/WebView inputs
        try {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("sarvesh", text))
        } catch (_: Exception) {}

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ||
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE)

        if (typed && autoClickSend) {
            fun findSendBtn(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                val cd = n.contentDescription?.toString()?.lowercase()?.trim() ?: ""
                val txt = n.text?.toString()?.lowercase()?.trim() ?: ""
                val id = n.viewIdResourceName?.lowercase() ?: ""
                if (id.contains("voice") || id.contains("mic") || cd.contains("voice") || cd.contains("dictat")) return null
                if ((cd in SEND_LABELS || txt in SEND_LABELS || id.endsWith("/send")) && n.isEnabled) return n
                for (i in 0 until n.childCount) {
                    findSendBtn(n.getChild(i))?.let { return it }
                }
                return null
            }
            clickSelfOrParent(findSendBtn(root))
        }
        return typed
    }

    fun snapshotForeground(): ForegroundSnapshot? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString() ?: ""
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 2000) return
            n.text?.let { if (it.isNotBlank()) sb.append(it).append(" | ") }
            n.contentDescription?.let { if (it.isNotBlank() && sb.length < 1800) sb.append('[').append(it).append("] ") }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return ForegroundSnapshot(pkg, sb.toString())
    }

    fun clickTextSafe(t: String): String {
        if (isBlockedSensitiveClick(t)) return "blocked"
        val r = rootInActiveWindow ?: return "not_found"
        for (n0 in r.findAccessibilityNodeInfosByText(t)) {
            val label = ((n0.text?.toString() ?: "") + " " + (n0.contentDescription?.toString() ?: "")).trim()
            if (isBlockedSensitiveClick(label)) return "blocked"
            if (clickSelfOrParent(n0)) return "ok"
        }
        return "not_found"
    }

    fun clickText(t: String): Boolean = clickTextSafe(t) == "ok"

    fun screenSummary(): String {
        val root = rootInActiveWindow ?: return ""
        val pkg = root.packageName?.toString() ?: ""
        val lines = LinkedHashSet<String>()
        val buttons = LinkedHashSet<String>()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || (lines.size > 14 && buttons.size > 10)) return
            val txt = n.text?.toString()?.trim().orEmpty()
            val cd = n.contentDescription?.toString()?.trim().orEmpty()
            if (n.isClickable && (txt.isNotBlank() || cd.isNotBlank()) && buttons.size < 10) {
                val b = (if (txt.isNotBlank()) txt else cd).take(32)
                if (b.length >= 2) buttons.add(b)
            } else if (txt.length >= 3 && lines.size < 14) {
                lines.add(txt.take(90))
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        val sb = StringBuilder()
        if (pkg.isNotBlank()) sb.append("App: ").append(pkg.substringAfterLast('.')).append("\n")
        if (lines.isNotEmpty()) sb.append("Visible text:\n• ").append(lines.take(8).joinToString("\n• ")).append("\n")
        if (buttons.isNotEmpty()) sb.append("\nButtons you can tap:\n").append(buttons.joinToString(", "))
        return sb.toString().trim()
    }

    fun scroll(down: Boolean): Boolean {
        val r = rootInActiveWindow ?: return false
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isScrollable) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        val s = find(r) ?: return false
        return s.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    fun typeText(t: String): Boolean {
        val root = rootInActiveWindow ?: return false
        // Always back up to clipboard so user can paste manually if the field rejects direct setText
        try {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("sarvesh", t))
        } catch (_: Exception) {}

        var f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (f == null || !f.isEditable) {
            fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isEditable && n.isEnabled && n.isVisibleToUser) return n
                for (i in 0 until n.childCount) findEditable(n.getChild(i))?.let { return it }
                return null
            }
            f = findEditable(root)
        }
        val target = f ?: return false
        val a = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t) }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a) ||
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    fun screenText(): String {
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 1500) return
            n.text?.let { sb.append(it).append(" | ") }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(rootInActiveWindow)
        return sb.toString()
    }
}
