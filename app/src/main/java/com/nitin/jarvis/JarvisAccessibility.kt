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
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale

data class ForegroundSnapshot(val pkg: String, val text: String)

class JarvisAccessibility : AccessibilityService() {
    companion object {
        @Volatile var inst: JarvisAccessibility? = null
        @Volatile var lastActionDiag: String = "No auto-action run yet"
        @Volatile var lastGestureDiag: String = ""
        @Volatile var lastDumpPkg: String = ""
        @Volatile var lastDumpLineCount: Int = 0
        @Volatile var lastDumpClickableCount: Int = 0

        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private val SPOTIFY_PACKAGES = setOf("com.spotify.music")
        private val SEND_VIEW_IDS = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send"
        )
        private val SEND_LABELS = setOf("send", "send message", "भेजें", "सेंड", "submit", "send prompt")

        fun isIgnoredOverlayPackage(pkg: String, selfPkg: String): Boolean {
            if (pkg.isBlank() || pkg == selfPkg) return true
            val l = pkg.lowercase(Locale.ROOT)
            return l.contains("inputmethod") || l.contains("honeyboard") ||
                l.contains("swiftkey") || l.contains("systemui") ||
                l.contains("latinime") || l.contains("gboard")
        }

        fun isLauncherPackage(pkg: String): Boolean {
            val l = pkg.lowercase(Locale.ROOT)
            return l.contains("launcher") || l.contains("trebuchet") ||
                l.contains("nexuslauncher") || l.contains("quickstep") ||
                l == "com.miui.home" || l == "com.sec.android.app.launcher"
        }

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

    // Scans BOTH rootInActiveWindow AND interactive windows (preferring largest TYPE_APPLICATION window)
    // so keyboards, SystemUI, or floating overlays never hide the active game/app!
    private fun findWindowRoot(targetPkgs: Set<String> = emptySet()): AccessibilityNodeInfo? {
        try {
            val active = rootInActiveWindow
            if (active != null) {
                val activePkg = active.packageName?.toString().orEmpty()
                if (targetPkgs.isNotEmpty() && activePkg in targetPkgs) {
                    return active
                }
                if (targetPkgs.isEmpty() && !isIgnoredOverlayPackage(activePkg, packageName)) {
                    return active
                }
            }
            val winList = windows
            if (winList != null) {
                if (targetPkgs.isNotEmpty()) {
                    for (w in winList) {
                        if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                        val r = w.root ?: continue
                        val pkg = r.packageName?.toString().orEmpty()
                        if (pkg in targetPkgs) return r
                    }
                    for (w in winList) {
                        val r = w.root ?: continue
                        val pkg = r.packageName?.toString().orEmpty()
                        if (pkg in targetPkgs) return r
                    }
                    return null
                } else {
                    var bestAppRoot: AccessibilityNodeInfo? = null
                    var bestArea = -1L
                    val tmpRect = Rect()
                    for (w in winList) {
                        if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                        val r = w.root ?: continue
                        val pkg = r.packageName?.toString().orEmpty()
                        if (isIgnoredOverlayPackage(pkg, packageName)) continue
                        w.getBoundsInScreen(tmpRect)
                        val area = tmpRect.width().toLong().coerceAtLeast(1L) * tmpRect.height().toLong().coerceAtLeast(1L)
                        if (area > bestArea) {
                            bestArea = area
                            bestAppRoot = r
                        }
                    }
                    if (bestAppRoot != null) return bestAppRoot
                    for (w in winList) {
                        val r = w.root ?: continue
                        val pkg = r.packageName?.toString().orEmpty()
                        if (!isIgnoredOverlayPackage(pkg, packageName)) return r
                    }
                }
            }
            return if (targetPkgs.isEmpty() && active != null && active.packageName?.toString() != packageName) active else null
        } catch (_: Exception) {
            return rootInActiveWindow
        }
    }

    fun currentForegroundPackage(): String {
        val pkg = findWindowRoot(emptySet())?.packageName?.toString().orEmpty()
        return if (isIgnoredOverlayPackage(pkg, packageName)) "" else pkg
    }

    private fun tapScreenPoint(x: Float, y: Float, holdMs: Long = 95L): Boolean {
        return try {
            val dm = resources.displayMetrics
            val cx = x.coerceIn(1f, (dm.widthPixels - 2).coerceAtLeast(1).toFloat())
            val cy = y.coerceIn(1f, (dm.heightPixels - 2).coerceAtLeast(1).toFloat())
            val path = Path().apply { moveTo(cx, cy) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, holdMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val queued = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    lastGestureDiag = "OK (${cx.toInt()},${cy.toInt()})"
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    lastGestureDiag = "CANCELLED (${cx.toInt()},${cy.toInt()})"
                }
            }, null)
            if (!queued) lastGestureDiag = "REJECTED (${cx.toInt()},${cy.toInt()})"
            queued
        } catch (e: Exception) {
            lastGestureDiag = "ERR: ${e.message ?: "gesture"}"
            false
        }
    }

    // Dispatches a real touch gesture at Gemini Vision normalized coordinates (0..1000 x 0..1000)
    fun tapNormalizedPoint(normX: Int, normY: Int, holdMs: Long = 95L): Boolean {
        val nx = normX.coerceIn(5, 995)
        val ny = normY.coerceIn(5, 995)
        val dm = resources.displayMetrics
        val px = dm.widthPixels * (nx / 1000f)
        val py = dm.heightPixels * (ny / 1000f)
        val ok = tapScreenPoint(px, py, holdMs)
        lastActionDiag = if (ok) "Vision tap ($nx,$ny) → (${px.toInt()},${py.toInt()})" else "Vision tap FAILED ($nx,$ny)"
        return ok
    }

    private fun tapBounds(node: AccessibilityNodeInfo, holdMs: Long = 95L): Boolean {
        return try {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) return false
            tapScreenPoint(rect.exactCenterX(), rect.exactCenterY(), holdMs)
        } catch (_: Exception) {
            false
        }
    }

    private fun hasPositiveBounds(node: AccessibilityNodeInfo): Boolean {
        return try {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            rect.width() > 0 && rect.height() > 0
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
        clickSafeButtonFiltered(labels, targetPkgs, ::isBlockedSensitiveClick, preferGesture = false)

    fun clickSafeButtonFiltered(
        labels: Set<String>,
        targetPkgs: Set<String> = emptySet(),
        isBlocked: (String) -> Boolean,
        preferGesture: Boolean = false
    ): Boolean {
        val root = findWindowRoot(targetPkgs) ?: return false
        val rawLow = labels.map { it.lowercase(Locale.ROOT).trim() }.toSet()
        fun findHit(requireVisible: Boolean): AccessibilityNodeInfo? {
            fun walk(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
                if (n == null || depth > 36) return null
                val okVis = if (requireVisible) n.isVisibleToUser else hasPositiveBounds(n)
                if (okVis && n.isEnabled) {
                    val txtRaw = n.text?.toString()?.trim().orEmpty()
                    val cdRaw = n.contentDescription?.toString()?.trim().orEmpty()
                    val txtLow = txtRaw.lowercase(Locale.ROOT)
                    val cdLow = cdRaw.lowercase(Locale.ROOT)
                    if (!isBlocked("$txtRaw $cdRaw")) {
                        val hitTxt = txtRaw.isNotBlank() && (txtLow in rawLow || StreakPilot.matchesSafeLabel(txtRaw, labels))
                        val hitCd = cdRaw.isNotBlank() && (cdLow in rawLow || StreakPilot.matchesSafeLabel(cdRaw, labels))
                        if (hitTxt || hitCd) return n
                    }
                }
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)?.let { return it }
                return null
            }
            return walk(root, 0)
        }
        val hit = findHit(requireVisible = true) ?: findHit(requireVisible = false) ?: return false
        val ok = clickOrTapDeep(hit, allowGesture = true, preferGesture = preferGesture)
        if (ok) {
            val lbl = (hit.text?.toString().orEmpty().ifBlank { hit.contentDescription?.toString().orEmpty() }).take(24)
            lastActionDiag = "Auto-advanced '$lbl' (${if (preferGesture) "gesture" else "click"})"
        }
        return ok
    }

    // For real games (Flutter/Unity/Compose/React Native), preferGesture=true sends a real 95ms touch stroke
    // at node center because ACTION_CLICK frequently returns true without triggering game touch listeners!
    private fun clickOrTapDeep(
        n0: AccessibilityNodeInfo?,
        allowGesture: Boolean = true,
        preferGesture: Boolean = false
    ): Boolean {
        if (n0 == null) return false
        if (preferGesture && allowGesture) {
            if (tapBounds(n0, holdMs = 95L)) return true
            var p = n0.parent
            var d = 0
            while (p != null && d < 4) {
                if (tapBounds(p, holdMs = 95L)) return true
                p = p.parent
                d++
            }
        }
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
        return if (allowGesture) tapBounds(n0, holdMs = 95L) else false
    }

    data class ScreenDump(
        val pkg: String,
        val lines: List<String>,
        val clickables: List<String>,
        val hasEditable: Boolean
    )

    private fun hasClickableAncestor(node: AccessibilityNodeInfo?, maxDepth: Int = 5): Boolean {
        var p = node?.parent
        var d = 0
        while (p != null && d < maxDepth) {
            if (p.isClickable && p.isEnabled) return true
            p = p.parent
            d++
        }
        return false
    }

    fun collectScreenDump(targetPkgs: Set<String> = emptySet()): ScreenDump? {
        val root = findWindowRoot(targetPkgs) ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == packageName) return null
        val lines = ArrayList<String>()
        val seenLines = HashSet<String>()
        val clickables = ArrayList<String>()
        val seenClick = HashSet<String>()
        var hasEdit = false

        fun collectPass(requireVisible: Boolean) {
            fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 48 || (lines.size > 110 && clickables.size > 60)) return
                val okVis = if (requireVisible) n.isVisibleToUser else hasPositiveBounds(n)
                if (okVis) {
                    if (n.isEditable && n.isEnabled) hasEdit = true
                    val txt = n.text?.toString()?.trim().orEmpty()
                    val cd = n.contentDescription?.toString()?.trim().orEmpty()
                    val isClickLike = n.isClickable || hasClickableAncestor(n, maxDepth = 5)
                    if (txt.isNotBlank() && seenLines.add(txt)) lines.add(txt)
                    if (cd.isNotBlank() && cd != txt && seenLines.add(cd)) lines.add(cd)
                    if (isClickLike && n.isEnabled) {
                        val lbl = if (txt.isNotBlank()) txt else cd
                        if (lbl.isNotBlank() && lbl.length <= 64 && seenClick.add(lbl.lowercase(Locale.ROOT))) {
                            clickables.add(lbl)
                        }
                    }
                }
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            walk(root, 0)
        }
        collectPass(requireVisible = true)
        if (lines.size < 2 && clickables.isEmpty()) {
            collectPass(requireVisible = false)
        }
        lastDumpPkg = pkg
        lastDumpLineCount = lines.size
        lastDumpClickableCount = clickables.size
        return ScreenDump(pkg, lines, clickables, hasEdit)
    }

    // Flexible exact/normalized option tapper for Duolingo word-bank tiles, photo cards, MCQs & Matiks buttons
    fun tapGameOption(
        answerText: String,
        targetPkgs: Set<String>,
        isBlocked: (String) -> Boolean,
        preferGesture: Boolean = true
    ): Boolean {
        val want = StreakPilot.normalizeLabel(answerText)
        val wantRaw = answerText.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        if (wantRaw.isBlank()) return false
        val root = findWindowRoot(targetPkgs) ?: return false
        val minCardY = (resources.displayMetrics.heightPixels * 0.20f).toInt()
        val rect = Rect()

        fun searchPass(requireVisible: Boolean): AccessibilityNodeInfo? {
            var bestNode: AccessibilityNodeInfo? = null
            var bestScore = Int.MIN_VALUE
            fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 48) return
                val okVis = if (requireVisible) n.isVisibleToUser else hasPositiveBounds(n)
                if (okVis && n.isEnabled) {
                    val txtOrig = n.text?.toString()?.trim().orEmpty()
                    val cdOrig = n.contentDescription?.toString()?.trim().orEmpty()
                    val txtRaw = txtOrig.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
                    val cdRaw = cdOrig.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
                    val txtNorm = StreakPilot.normalizeLabel(txtOrig)
                    val cdNorm = StreakPilot.normalizeLabel(cdOrig)
                    val id = n.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
                    val isMeta = id.contains("timer") || id.contains("score") || id.contains("clock") || id.contains("streak") || id.contains("heart")
                    if (!isMeta && !isBlocked("$txtOrig $cdOrig")) {
                        val isExact = (txtRaw == wantRaw || cdRaw == wantRaw || (want.isNotBlank() && (txtNorm == want || cdNorm == want)))
                        val isContains = !isExact && wantRaw.length >= 2 &&
                            ((txtRaw.contains(wantRaw) && txtRaw.length <= wantRaw.length + 14) ||
                                (cdRaw.contains(wantRaw) && cdRaw.length <= wantRaw.length + 14) ||
                                (want.length >= 2 && ((txtNorm.contains(want) && txtNorm.length <= want.length + 14) ||
                                    (cdNorm.contains(want) && cdNorm.length <= want.length + 14))))
                        if (isExact || isContains) {
                            n.getBoundsInScreen(rect)
                            if (rect.width() > 0 && rect.height() > 0) {
                                var score = if (isExact) 100 else 40
                                if (n.isClickable || hasClickableAncestor(n, 5)) score += 60
                                if (rect.centerY() >= minCardY) score += 25
                                if (score >= bestScore) {
                                    bestScore = score
                                    bestNode = n
                                }
                            }
                        }
                    }
                }
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            walk(root, 0)
            return bestNode
        }

        val hit = searchPass(requireVisible = true) ?: searchPass(requireVisible = false) ?: return false
        val ok = clickOrTapDeep(hit, allowGesture = true, preferGesture = preferGesture)
        if (ok) lastActionDiag = "Tapped '$answerText' (${if (preferGesture) "gesture" else "click"})"
        return ok
    }

    // Exact numeric/symbol choice button tap for Matiks-style math screens
    fun clickExactAnswer(
        answerText: String,
        targetPkgs: Set<String>,
        isBlocked: (String) -> Boolean
    ): Boolean = tapGameOption(answerText, targetPkgs, isBlocked, preferGesture = true)

    // Taps digit-by-digit keypad keys (e.g. "144" -> '1','4','4', then OK/=/Submit/Check)
    fun tapKeypadSequence(
        answerText: String,
        targetPkgs: Set<String>,
        isBlocked: (String) -> Boolean,
        onDone: (Boolean) -> Unit
    ) {
        val clean = answerText.trim()
        if (clean.isEmpty() || !clean.all { it.isDigit() || it == '-' || it == '.' }) {
            onDone(false)
            return
        }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val chars = clean.toList()
        var idx = 0
        fun step() {
            if (idx < chars.size) {
                val ch = chars[idx].toString()
                val ok = tapGameOption(ch, targetPkgs, isBlocked, preferGesture = true)
                if (!ok) {
                    onDone(false)
                    return
                }
                idx++
                h.postDelayed({ step() }, 170L)
            } else {
                h.postDelayed({
                    val submitLabels = setOf("=", "ok", "okay", "submit", "check", "enter", "done", "next", "✓", "✔", "↵")
                    clickSafeButtonFiltered(submitLabels, targetPkgs, isBlocked, preferGesture = true)
                    lastActionDiag = "Keypad entered '$clean'"
                    onDone(true)
                }, 180L)
            }
        }
        step()
    }

    // Types answer into Duolingo/quiz EditText and optionally clicks Check/Submit
    fun typeGameAnswer(text: String, targetPkgs: Set<String>, autoCheck: Boolean, isBlocked: (String) -> Boolean): Boolean {
        val root = findWindowRoot(targetPkgs) ?: return false
        var target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (target == null || !target.isEditable) {
            fun findEdit(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (n == null) return null
                if (n.isEditable && n.isEnabled && n.isVisibleToUser) return n
                for (i in 0 until n.childCount) findEdit(n.getChild(i))?.let { return it }
                return null
            }
            target = findEdit(root)
        }
        val field = target ?: return false
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (typed && autoCheck) {
            val checkLabels = setOf("check", "submit", "done", "continue", "जाँचें", "चेक")
            clickSafeButtonFiltered(checkLabels, targetPkgs, isBlocked)
        }
        if (typed) lastActionDiag = "Typed quiz answer '$text'"
        return typed
    }

    // Searches inside ANY app (Gmail for "upwork", Outlook, WhatsApp, WorkIndia, Apna, Play Store, etc.)
    fun searchInApp(targetPkgs: Set<String>, query: String, onDone: (Boolean, String) -> Unit) {
        val q = query.trim()
        if (q.isBlank()) {
            onDone(false, "Empty query")
            return
        }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        var tries = 0
        var openedSearch = false
        var typed = false

        fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isEditable && n.isEnabled && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) findEditable(n.getChild(i))?.let { return it }
            return null
        }

        fun findSearchOpener(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            val txt = n.text?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val cd = n.contentDescription?.toString()?.lowercase(Locale.ROOT)?.trim().orEmpty()
            val id = n.viewIdResourceName?.lowercase(Locale.ROOT).orEmpty()
            if (n.isVisibleToUser && n.isEnabled) {
                val isSearchBar = id.contains("open_search") || id.contains("search_bar") ||
                    id.contains("search_view") || id.contains("search_src") ||
                    id.contains("action_search") || id.contains("menu_search") ||
                    cd == "search" || cd.startsWith("search ") || cd.contains("search in mail") ||
                    cd.contains("search mail") || txt.contains("search in mail") || txt == "search" ||
                    txt.contains("search mail") || txt.contains("खोजें") || cd.contains("खोजें")
                val isClear = id.contains("clear") || cd.contains("clear") || cd.contains("voice") || cd.contains("mic")
                if (isSearchBar && !isClear && !isBlockedSensitiveClick("$txt $cd")) return n
            }
            for (i in 0 until n.childCount) findSearchOpener(n.getChild(i))?.let { return it }
            return null
        }

        fun step() {
            tries++
            val root = findWindowRoot(targetPkgs)
            val curPkg = root?.packageName?.toString().orEmpty()
            if (root != null && (targetPkgs.isEmpty() || curPkg in targetPkgs)) {
                val edit = findEditable(root)
                if (edit != null && !typed) {
                    edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    edit.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, q)
                    }
                    if (edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                        typed = true
                        // Submit search via IME action (API 30+) or clicking search suggestion
                        if (Build.VERSION.SDK_INT >= 30) {
                            val imeOk = edit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                            if (imeOk) {
                                lastActionDiag = "Searched '$q' in $curPkg"
                                onDone(true, "Searched '$q' in $curPkg")
                                return
                            }
                        }
                        h.postDelayed({
                            val r2 = findWindowRoot(targetPkgs)
                            if (r2 != null) {
                                val suggLabels = setOf(
                                    q.lowercase(Locale.ROOT),
                                    "search for \"$q\"".lowercase(Locale.ROOT),
                                    "search for '$q'".lowercase(Locale.ROOT),
                                    "search", "खोजें"
                                )
                                val submitted = clickSafeButtonFiltered(suggLabels, targetPkgs, ::isBlockedSensitiveClick)
                                lastActionDiag = if (submitted) "Searched & opened '$q' in $curPkg" else "Typed '$q' in $curPkg search"
                                onDone(true, lastActionDiag)
                            } else {
                                onDone(true, "Typed '$q' in $curPkg search")
                            }
                        }, 380L)
                        return
                    }
                } else if (!openedSearch) {
                    val opener = findSearchOpener(root)
                    if (opener != null && clickOrTapDeep(opener, allowGesture = true)) {
                        openedSearch = true
                        h.postDelayed({ step() }, 450L)
                        return
                    }
                }
            }
            if (tries < 14) {
                h.postDelayed({ step() }, 380L)
            } else {
                onDone(false, "Search box nahi mila in $curPkg")
            }
        }
        h.postDelayed({ step() }, 650L)
    }

    // API 30+ in-memory screenshot capture (zero disk save!) for Canvas/WebGL games & visual Q&A
    fun captureScreenBitmap(onResult: (android.graphics.Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            onResult(null)
            return
        }
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hw = android.graphics.Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            val soft = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            screenshot.hardwareBuffer.close()
                            onResult(soft)
                        } catch (_: Exception) {
                            onResult(null)
                        }
                    }
                    override fun onFailure(errorCode: Int) {
                        onResult(null)
                    }
                }
            )
        } catch (_: Exception) {
            onResult(null)
        }
    }

    fun snapshotForeground(targetPkgs: Set<String> = emptySet()): ForegroundSnapshot? {
        val root = findWindowRoot(targetPkgs) ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == packageName) return null
        val sb = StringBuilder()
        fun walk(n: AccessibilityNodeInfo?) {
            if (n == null || sb.length > 3500) return
            n.text?.let { if (it.isNotBlank()) sb.append(it).append('\n') }
            n.contentDescription?.let { if (it.isNotBlank() && sb.length < 3300) sb.append('[').append(it).append("]\n") }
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

    fun swipeVertical(swipeUp: Boolean = true, durationMs: Long = 280L): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(320).toFloat()
        val h = dm.heightPixels.coerceAtLeast(640).toFloat()
        val x1 = w * 0.52f
        val x2 = w * 0.50f
        val y1 = if (swipeUp) h * 0.78f else h * 0.26f
        val y2 = if (swipeUp) h * 0.22f else h * 0.78f
        return try {
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(140L, 650L))
            val ok = dispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        lastGestureDiag = "SWIPE OK (${y1.toInt()}→${y2.toInt()})"
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        lastGestureDiag = "SWIPE CANCEL"
                    }
                },
                null
            )
            lastGestureDiag = if (ok) "SWIPE SENT (${y1.toInt()}→${y2.toInt()})" else "SWIPE FAIL"
            ok
        } catch (e: Exception) {
            lastGestureDiag = "SWIPE ERR: ${e.javaClass.simpleName}"
            false
        }
    }

    fun scroll(down: Boolean): Boolean {
        val fg = currentForegroundPackage()
        if (fg == SocialPilot.PKG_INSTAGRAM || fg == SocialPilot.PKG_YOUTUBE) {
            if (swipeVertical(swipeUp = down)) return true
        }
        val r = findWindowRoot() ?: return swipeVertical(swipeUp = down)
        fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (n.isScrollable) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
            return null
        }
        val s = find(r) ?: return swipeVertical(swipeUp = down)
        val ok = s.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
        return if (ok) true else swipeVertical(swipeUp = down)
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
