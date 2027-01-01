package com.nitin.jarvis

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.util.Locale

// Real Instagram Reels & YouTube Shorts Auto-Scroller + Gallery Video Handoff (Sarvesh v2.9.14).
// - Uses real dispatchGesture vertical swipes (works on Reels ViewPager2 & YT Shorts where ACTION_SCROLL fails!)
// - Stops automatically on Stop button, voice "scroll band karo", or 30 reels / 15 min max.
// - Never auto-taps Share/Post/Upload/Publish without user review!
object SocialPilot {
    const val PKG_INSTAGRAM = "com.instagram.android"
    const val PKG_YOUTUBE = "com.google.android.youtube"

    private const val MAX_SCROLL_MS = 15 * 60_000L
    private const val MAX_REELS = 30

    private val h = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null

    @Volatile var isActive: Boolean = false
    @Volatile var activeApp: String = ""
    @Volatile var activePkg: String = ""
    @Volatile var statusText: String = "Idle"
    @Volatile var scrolledCount: Int = 0
    private var startedAt: Long = 0L
    private var triedTabTap: Boolean = false

    fun hasVideoReadPermission(c: Context): Boolean {
        return when {
            Build.VERSION.SDK_INT >= 34 -> {
                c.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
                    c.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            }
            Build.VERSION.SDK_INT >= 33 -> {
                c.checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
            }
            else -> {
                c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
        }
    }

    fun targetPackageFor(appRaw: String): Pair<String, String>? {
        return when (appRaw.lowercase(Locale.ROOT).trim()) {
            "instagram", "insta", "ig", "इंस्टाग्राम" -> "Instagram" to PKG_INSTAGRAM
            "youtube", "yt", "shorts", "यूट्यूब" -> "YouTube" to PKG_YOUTUBE
            else -> null
        }
    }

    fun startReelScroll(
        c: Context,
        appRaw: String,
        swipeUp: Boolean = true,
        intervalSecRaw: Int = 5,
        single: Boolean = false,
        alert: (String) -> Unit
    ): String {
        val acc = JarvisAccessibility.inst
            ?: return "!Auto-scroll ke liye Accessibility ON (ya OFF→ON) karein."

        val appKey = appRaw.lowercase(Locale.ROOT).trim()
        val intervalMs = intervalSecRaw.coerceIn(3, 30) * 1000L

        if (single) {
            val ok = acc.swipeVertical(swipeUp = swipeUp)
            return if (ok) "=Scroll kar diya!" else "!Swipe fail hua — screen check karein."
        }

        val resolved = targetPackageFor(appKey)
        if (appKey != "current" && appKey.isNotBlank() && resolved == null) {
            return "!Ye app scroll list mein nahi hai — Instagram ya YouTube khol kar bolein."
        }

        val label: String
        val pkg: String
        var launched = false

        if (resolved != null) {
            label = resolved.first
            pkg = resolved.second
            val fg = acc.currentForegroundPackage()
            if (fg != pkg) {
                val li = c.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                } ?: return "!$label app phone par installed nahi mila."
                try {
                    acc.startActivity(li)
                    launched = true
                } catch (e: Exception) {
                    return "!$label khul nahi paya: ${e.message ?: "error"}"
                }
            }
        } else {
            val fg = acc.currentForegroundPackage()
            if (fg.isBlank() || fg == c.packageName || JarvisAccessibility.isLauncherPackage(fg)) {
                return "!Pehle Instagram Reels ya YouTube Shorts kholein, phir 'reels scroll karo' bolein."
            }
            pkg = fg
            label = when (fg) {
                PKG_INSTAGRAM -> "Instagram"
                PKG_YOUTUBE -> "YouTube"
                else -> fg.substringAfterLast('.')
            }
        }

        stop(silent = true)
        StreakPilot.stop(silent = true)

        isActive = true
        activeApp = label
        activePkg = pkg
        scrolledCount = 0
        startedAt = System.currentTimeMillis()
        triedTabTap = false
        statusText = "$label: ${if (launched) "tab khol raha hoon…" else "auto-scroll ON (${intervalMs / 1000L}s)"}"

        if (android.provider.Settings.canDrawOverlays(c) && !FloatingSidebarService.isRunning) {
            FloatingSidebarService.start(c.applicationContext)
        }
        FloatingSidebarService.refreshState()

        val appCtx = c.applicationContext
        val r = object : Runnable {
            override fun run() {
                if (!isActive) return
                val now = System.currentTimeMillis()
                if (now - startedAt > MAX_SCROLL_MS || scrolledCount >= MAX_REELS) {
                    val cnt = scrolledCount
                    stop(silent = true)
                    val msg = "$label auto-scroll ruka ($cnt swipe)."
                    statusText = msg
                    alert(msg)
                    FloatingSidebarService.refreshState()
                    return
                }
                val a = JarvisAccessibility.inst
                if (a == null) {
                    statusText = "Acc OFF — auto-scroll paused"
                    FloatingSidebarService.refreshState()
                    h.postDelayed(this, 2000L)
                    return
                }
                val fg = a.currentForegroundPackage()
                if (fg.isNotBlank() && fg != activePkg && !JarvisAccessibility.isIgnoredOverlayPackage(fg, appCtx.packageName)) {
                    statusText = "Paused ($label band hai)"
                    FloatingSidebarService.refreshState()
                    h.postDelayed(this, 2000L)
                    return
                }

                // On first tick after opening Instagram/YouTube, try tapping the Reels/Shorts tab once!
                if (!triedTabTap && (activePkg == PKG_INSTAGRAM || activePkg == PKG_YOUTUBE)) {
                    triedTabTap = true
                    val tabLabels = if (activePkg == PKG_INSTAGRAM) {
                        setOf("reels", "रील्स", "reel")
                    } else {
                        setOf("shorts", "शॉर्ट्स", "short")
                    }
                    if (a.clickSafeButtonFiltered(tabLabels, setOf(activePkg), StreakPilot::isBlockedGamePromo, preferGesture = true)) {
                        statusText = if (activePkg == PKG_INSTAGRAM) "Reels tab khola…" else "Shorts tab khola…"
                        FloatingSidebarService.refreshState()
                        h.postDelayed(this, 1150L)
                        return
                    }
                }

                val ok = a.swipeVertical(swipeUp = swipeUp)
                if (ok) {
                    scrolledCount++
                    statusText = "Swipe #$scrolledCount (${intervalMs / 1000L}s)"
                } else {
                    statusText = "Swipe retry…"
                }
                FloatingSidebarService.refreshState()
                h.postDelayed(this, intervalMs)
            }
        }
        tickRunnable = r
        h.postDelayed(r, if (launched) 1400L else 400L)

        val tabWord = if (pkg == PKG_INSTAGRAM) "Reels" else if (pkg == PKG_YOUTUBE) "Shorts" else "Feed"
        return "=$label $tabWord auto-scroll shuru (${intervalMs / 1000L}s)! Band karne ke liye 'scroll band karo' bolein ya Sidebar par ■ dabayein."
    }

    fun stop(silent: Boolean = false) {
        tickRunnable?.let { h.removeCallbacks(it) }
        tickRunnable = null
        val old = activeApp
        val cnt = scrolledCount
        isActive = false
        activeApp = ""
        activePkg = ""
        if (!silent) {
            statusText = if (old.isNotBlank()) "$old scroll band ($cnt swipes)." else "Idle"
        }
        FloatingSidebarService.refreshState()
    }

    data class GalleryVideo(val uri: Uri, val name: String)

    fun findLatestGalleryVideo(c: Context): GalleryVideo? {
        if (!hasVideoReadPermission(c)) return null
        val proj = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
        val sort = "${MediaStore.Video.Media.DATE_ADDED} DESC"
        var cur: Cursor? = null
        return try {
            cur = c.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj, null, null, sort)
            if (cur != null && cur.moveToFirst()) {
                val id = cur.getLong(0)
                val name = cur.getString(1) ?: "video.mp4"
                val uri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString())
                GalleryVideo(uri, name)
            } else null
        } catch (_: Exception) {
            null
        } finally {
            try { cur?.close() } catch (_: Exception) {}
        }
    }

    // Hands off a Gallery video URI directly into Instagram (Reels/Post composer) or YouTube (Shorts/Upload editor).
    // SAFE: Never auto-taps Share/Post/Publish/Upload — user reviews caption/music and posts themselves!
    fun shareVideoToTarget(c: Context, videoUri: Uri, targetApp: String): Pair<Boolean, String> {
        val norm = if (targetApp.lowercase(Locale.ROOT).let { it.contains("youtube") || it.contains("yt") || it.contains("short") }) "youtube" else "instagram"
        val pkg = if (norm == "youtube") PKG_YOUTUBE else PKG_INSTAGRAM
        val label = if (norm == "youtube") "YouTube Shorts/Upload" else "Instagram Reels/Post"
        val hasPkg = c.packageManager.getLaunchIntentForPackage(pkg) != null

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, videoUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (hasPkg) setPackage(pkg)
        }
        return try {
            c.startActivity(if (hasPkg) sendIntent else Intent.createChooser(sendIntent, "$label mein kholein").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true to if (hasPkg) {
                "$label composer mein video load kar diya! Caption/music check karke khud Post/Share dabayein."
            } else {
                "$label installed nahi mila — share chooser khol diya hai."
            }
        } catch (_: Exception) {
            try {
                val fallback = Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "video/*"
                        putExtra(Intent.EXTRA_STREAM, videoUri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                    "$label mein share karein"
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(fallback)
                true to "Video share sheet khol di — $label chunein aur caption check karke khud Post karein."
            } catch (e: Exception) {
                false to "Video share fail: ${e.message ?: "error"}"
            }
        }
    }

    fun launchVideoHandoff(c: Context, targetApp: String, autoLatest: Boolean): String {
        val norm = if (targetApp.lowercase(Locale.ROOT).let { it.contains("youtube") || it.contains("yt") || it.contains("short") }) "youtube" else "instagram"
        val label = if (norm == "youtube") "YouTube" else "Instagram"

        if (autoLatest && hasVideoReadPermission(c)) {
            val latest = findLatestGalleryVideo(c)
            if (latest != null) {
                val (_, msg) = shareVideoToTarget(c, latest.uri, norm)
                return "=${latest.name}: $msg"
            }
        }

        val i = Intent(c, VideoShareActivity::class.java).apply {
            putExtra("target", norm)
            putExtra("auto_latest", autoLatest)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            c.startActivity(i)
            "=Gallery khol raha hoon — video chuno, main seedha $label mein load kar dunga (Share/Post aap khud confirm karoge)!"
        } catch (e: Exception) {
            "!Gallery khul nahi paya: ${e.message ?: "error"}"
        }
    }
}
