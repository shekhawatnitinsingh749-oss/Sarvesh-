package com.nitin.jarvis

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

data class ForegroundSnapshot(val pkg: String, val text: String)

class JarvisAccessibility : AccessibilityService() {
    companion object {
        @Volatile var inst: JarvisAccessibility? = null
        @Volatile var lastActionDiag: String = "No auto-action run yet"

        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private val SPOTIFY_PACKAGES = setOf("com.spotify.music")
        private val SEND_VIEW_IDS = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send"
        )
        private val SEND_LABELS = setOf("send", "send message", "भेजें", "सेंड", "submit", "send prompt")

        fun isBlockedSensitiveClick(label: String): Boolean {
            val l = label.lowercase(Locale.ROOT).trim()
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

    override fun onServiceConnected() {
        inst = this
        lastActionDiag = "Accessibility CONNECTED"
    }

    override fun onDestroy() {
        inst = null
        lastActionDiag = "Accessibility DISCONNECTED"
        super.onDestroy()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun back() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun recents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun notifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun screenshot(): Boolean = if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
    fun lock(): Boolean = if (Build.VERSION.SDK_INT >= 28) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false

    // Scans BOTH rootInActiveWindow AND interactive windows so Gboard/IME keyboard never hides the target app!
    private fun findWindowRoot(targetPkgs: Set<String> = emptySet()): AccessibilityNodeInfo? {
        try {
            val active = rootInActiveWindow
            if (active != null) {
                val activePkg = active.packageName?.toString().orEmpty()
                if (targetPkgs.isEmpty() || activePkg in targetPkgs) {
                    if (activePkg != "com.google.android.inputmethod.latin") return active
                }
            }
            val winList = windows
            if (winList != null) {
                for (w in winList) {
                    val r = w.root ?: continue
                    val pkg = r.packageName?.toString().orEmpty()
                    if (pkg.isBlank() || pkg == packageName) continue
                    if (targetPkgs.isNotEmpty() && pkg in targetPkgs) return r
                }
                if (targetPkgs.isEmpty()) {
                    for (w in winList) {
                        val r = w.root ?: continue
                        val pkg = r.packageName?.toString().orEmpty()
                        if (pkg.isNotBlank() && pkg != packageName &&
                            !pkg.contains("inputmethod") && !pkg.contains("systemui")) {
                            return r
                        }
                    }
                }
            }
            return active
        } catch (_: Exception) {
            return rootInActiveWindow
        }
    }

    private fun tapBounds(node: AccessibilityNodeInfo): Boolean {
        return try {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) return false
            val cx = rect.exactCenterX()
            val cy = rect.exactCenterY()
            val path = Path().apply { moveTo(cx, cy) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private fun clickOrTap(n0: AccessibilityNodeInfo?, allowGesture: Boolean = true): Boolean {
        if (n0 == null) return false
        if (n0.isClickable && n0.isEnabled && n0.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        var n = n0.parent
        var depth = 0
        while (n != null && depth < 5) {
            if (n.isClickable && n.isEnabled && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            n = n.parent
            depth++
        }
        return if (allowGesture) tapBounds(n0) else false
    }

    // Rock-solid WhatsApp Send: checks ALL windows (past Gboard!), exact ID, label, parent click, AND gesture tap fallback
    fun clickWhatsAppSend(): Boolean {
        val root = findWindowRoot(WHATSAPP_PACKAGES)
        if (root == null) {
            lastActionDiag = "WhatsApp window not found yet"
            return false
        }
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg !in WHATSAPP_PACKAGES) {
            lastActionDiag = "Active window is '$pkg', waiting for WhatsApp…"
            return false
        }

        // 1. Exact resource ID (fastest, language-independent)
        for (id in SEND_VIEW_IDS) {
            val nodes = try { root.findAccessibilityNodeInfosByViewId(id) } catch (_: Exception) { emptyList() }
            for (node in nodes) {
                if (!node.isVisibleToUser || !node.isEnabled) continue
                val cd = node.contentDescription?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
                if (cd.contains("voice") || cd.contains("audio") || cd.contains("वॉयस") || cd.contains("ऑडियो")) continue
                if (clickOrTap(node, allowGesture = true)) {
                    lastActionDiag = "Sent via $id"
                    return true
                }
            }
        }

        // 2. Tree scan fallback for contentDescription / text matching Send / भेजें
        fun findSend(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            val id = n.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
            if (id.contains("voice_note") || id.contains("mic")) return null
            val cd = n.contentDescription?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val txt = n.text?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            if (n.isVisibleToUser && n.isEnabled && (cd in SEND_LABELS || txt in SEND_LABELS)) return n
            for (i in 0 until n.childCount) {
                findSend(n.getChild(i))?.let { return it }
            }
            return null
        }

        val sendNode = findSend(root)
        if (sendNode != null && clickOrTap(sendNode, allowGesture = true)) {
            lastActionDiag = "Sent via Send label/gesture"
            return true
        }
        lastActionDiag = "WhatsApp open, Send button not clickable/visible yet"
        return false
    }

    // Attempts to start playback on Spotify search results (safe, skips nav/back/clear buttons)
    fun clickSpotifyPlay(query: String): Boolean {
        val root = findWindowRoot(SPOTIFY_PACKAGES) ?: return false
        if (root.packageName?.toString() !in SPOTIFY_PACKAGES) return false

        val qLow = query.lowercase(Locale.ROOT).trim()
        var bestPlayBtn: AccessibilityNodeInfo? = null
        var bestRow: AccessibilityNodeInfo? = null

        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null) return
            val cd = n.contentDescription?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val txt = n.text?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val id = n.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()

            if (n.isVisibleToUser && n.isEnabled) {
                val isNav = id.contains("search") || id.contains("clear") || id.contains("back") ||
                    cd.contains("clear") || cd.contains("back") || cd.contains("home") || cd.contains("library")
                if (!isNav) {
                    if ((cd == "play" || cd.startsWith("play ") || txt == "play" || cd.contains("बजाएँ")) && !cd.contains("playlist")) {
                        if (bestPlayBtn == null) bestPlayBtn = n
                    } else if (bestRow == null && qLow.isNotBlank() &&
                        (txt.contains(qLow) || cd.contains(qLow)) &&
                        !txt.equals(qLow, true) && n.isClickable &&
                        !isBlockedSensitiveClick("$txt $cd")) {
                        bestRow = n
                    }
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)

        val playBtn = bestPlayBtn
        if (playBtn != null && clickOrTap(playBtn, allowGesture = true)) {
            lastActionDiag = "Clicked Spotify Play button"
            return true
        }
        val row = bestRow
        if (row != null && clickOrTap(row, allowGesture = true)) {
            lastActionDiag = "Opened top Spotify result for '$query'"
            return true
        }
        return false
    }

    // Finds the active editable field inside an app (Claude, ChatGPT, Gemini, WhatsApp, etc.), types/pastes text, and optionally clicks Send
    fun enterTextInPackage(targetPkgs: Set<String>, text: String, autoClickSend: Boolean = true): Boolean {
        val root = findWindowRoot(targetPkgs) ?: return false
        val pkg = root.packageName?.toString().orEmpty()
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
                val cd = n.contentDescription?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
                val txt = n.text?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
                val id = n.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
                if (id.contains("voice") || id.contains("mic") || cd.contains("voice") || cd.contains("dictat") || cd.contains("attach")) return null
                if (n.isVisibleToUser && n.isEnabled &&
                    (cd in SEND_LABELS || txt in SEND_LABELS || id.endsWith("/send") || cd.contains("send message"))) {
                    return n
                }
                for (i in 0 until n.childCount) {
                    findSendBtn(n.getChild(i))?.let { return it }
                }
                return null
            }
            val sendBtn = findSendBtn(findWindowRoot(targetPkgs) ?: root)
            if (sendBtn != null && !isBlockedSensitiveClick(sendBtn.contentDescription?.toString().orEmpty())) {
                val clicked = clickOrTap(sendBtn, allowGesture = true)
                lastActionDiag = if (clicked) "Typed & sent in $pkg" else "Typed in $pkg (Send tap failed)"
            } else {
                lastActionDiag = "Typed in $pkg (Send button not found)"
            }
        } else if (typed) {
            lastActionDiag = "Typed in $pkg"
        }
        return typed
    }

    fun clickSafeButtonLabel(labels: Set<String>, targetPkgs: Set<String> = emptySet()): Boolean =
        clickSafeButtonFiltered(labels, targetPkgs, ::isBlockedSensitiveClick)

    fun clickSafeButtonFiltered(
        labels: Set<String>,
        targetPkgs: Set<String> = emptySet(),
        isBlocked: (String) -> Boolean
    ): Boolean {
        val root = findWindowRoot(targetPkgs) ?: return false
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            val txt = n.text?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val cd = n.contentDescription?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            if (n.isVisibleToUser && n.isEnabled && (txt in labels || cd in labels) &&
                !isBlocked("$txt $cd")) {
                return n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))?.let { return it }
            return null
        }
        val hit = walk(root) ?: return false
        val ok = clickOrTap(hit, allowGesture = true)
        if (ok) {
            val lbl = (hit.text?.toString().orEmpty().ifBlank { hit.contentDescription?.toString().orEmpty() }).take(24)
            lastActionDiag = "Auto-advanced '$lbl'"
        }
        return ok
    }

    // Exact numeric/symbol choice button tap for Matiks-style math screens
    fun clickExactAnswer(
        answerText: String,
        targetPkgs: Set<String>,
        isBlocked: (String) -> Boolean
    ): Boolean {
        val want = answerText.trim().lowercase(Locale.ROOT)
        if (want.isBlank()) return false
        val root = findWindowRoot(targetPkgs) ?: return false
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            val txt = n.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val cd = n.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val id = n.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
            val isMeta = id.contains("timer") || id.contains("score") || id.contains("clock") || id.contains("streak")
            if (n.isVisibleToUser && n.isEnabled && !isMeta && (txt == want || cd == want) &&
                !isBlocked("$txt $cd") && (n.isClickable || n.parent?.isClickable == true)) {
                return n
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))?.let { return it }
            return null
        }
        val hit = walk(root) ?: return false
        val ok = clickOrTap(hit, allowGesture = true)
        if (ok) lastActionDiag = "Tapped math answer '$answerText'"
        return ok
    }

    fun snapshotForeground(targetPkgs: Set<String> = emptySet()): ForegroundSnapshot? {
        val root = findWindowRoot(targetPkgs) ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 2400) return
            n.text?.let { if (it.isNotBlank()) sb.append(it).append('\n') }
            n.contentDescription?.let { if (it.isNotBlank() && sb.length < 2200) sb.append('[').append(it).append("]\n") }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(root)
        return ForegroundSnapshot(pkg, sb.toString())
    }

    fun clickTextSafe(t: String): String {
        if (isBlockedSensitiveClick(t)) return "blocked"
        val r = findWindowRoot() ?: return "not_found"
        for (n0 in r.findAccessibilityNodeInfosByText(t)) {
            val label = ((n0.text?.toString() ?: "") + " " + (n0.contentDescription?.toString() ?: "")).trim()
            if (isBlockedSensitiveClick(label)) return "blocked"
            if (clickOrTap(n0, allowGesture = true)) return "ok"
        }
        return "not_found"
    }

    fun clickText(t: String): Boolean = clickTextSafe(t) == "ok"

    fun screenSummary(): String {
        val root = findWindowRoot() ?: return ""
        val pkg = root.packageName?.toString().orEmpty()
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
        val r = findWindowRoot() ?: return false
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isScrollable) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        val s = find(r) ?: return false
        return s.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    fun typeText(t: String): Boolean {
        val root = findWindowRoot() ?: return false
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
        walk(findWindowRoot())
        return sb.toString()
    }
}
