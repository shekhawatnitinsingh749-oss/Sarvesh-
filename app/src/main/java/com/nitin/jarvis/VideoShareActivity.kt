package com.nitin.jarvis

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

// Clean zero-friction Gallery Video -> Instagram Reels / YouTube Shorts handoff activity (Sarvesh v2.9.14).
// Works on Android 8-16 with NO mandatory storage permission (uses system video picker),
// and also supports optional auto-picking the latest Gallery video when READ_MEDIA_VIDEO is granted.
class VideoShareActivity : Activity() {
    private val REQ_PICK_VIDEO = 4101
    private val REQ_VIDEO_PERM = 4102

    private var target: String = "instagram"
    private var autoLatest: Boolean = false
    private lateinit var statusTv: TextView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        target = intent.getStringExtra("target")?.lowercase()?.let {
            if (it.contains("youtube") || it.contains("yt") || it.contains("short")) "youtube" else "instagram"
        } ?: "instagram"
        autoLatest = intent.getBooleanExtra("auto_latest", false)

        val appLabel = if (target == "youtube") "YouTube Shorts / Upload" else "Instagram Reels / Post"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(UiTheme.BG)
            setPadding(dp(20), dp(42), dp(20), dp(24))
        }

        TextView(this).apply {
            text = "Gallery → $appLabel"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiTheme.INK)
            gravity = Gravity.CENTER
            root.addView(this)
        }
        statusTv = TextView(this).apply {
            text = "Video chuno — Sarvesh seedha $appLabel editor mein load kar dega. Final Share/Post aap khud confirm karoge."
            textSize = 12.5f
            setTextColor(UiTheme.MUTED)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(10), dp(6), dp(18))
            root.addView(this)
        }

        fun btn(label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(fg)
                gravity = Gravity.CENTER
                background = UiTheme.round(this@VideoShareActivity, bg, 14)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                setOnClickListener { onClick() }
                root.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }

        btn("Gallery se Video Chuno", UiTheme.RED, UiTheme.WHITE) { openPicker() }
        btn("Latest Video (Auto)", UiTheme.EMERALD, UiTheme.WHITE) { tryAutoLatestOrAskPerm() }
        btn("Band Karo", UiTheme.SOFT_RED, UiTheme.INK) { finish() }

        setContentView(root)

        if (savedInstanceState == null) {
            if (autoLatest && SocialPilot.hasVideoReadPermission(this)) {
                tryAutoLatestOrAskPerm()
            } else {
                openPicker()
            }
        }
    }

    private fun openPicker() {
        val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "video/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(Intent.createChooser(pick, "Video chuno"), REQ_PICK_VIDEO)
        } catch (e: Exception) {
            statusTv.text = "Video picker nahi khul paya: ${e.message ?: "error"}"
        }
    }

    private fun tryAutoLatestOrAskPerm() {
        if (!SocialPilot.hasVideoReadPermission(this)) {
            val perms = when {
                Build.VERSION.SDK_INT >= 34 -> arrayOf(
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                    android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                )
                Build.VERSION.SDK_INT >= 33 -> arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO)
                else -> arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            requestPermissions(perms, REQ_VIDEO_PERM)
            return
        }
        val latest = SocialPilot.findLatestGalleryVideo(this)
        if (latest == null) {
            statusTv.text = "Gallery mein koi video nahi mili — manual picker se chuno."
            return
        }
        shareAndFinish(latest.uri, latest.name)
    }

    private fun shareAndFinish(uri: Uri, name: String) {
        val (ok, msg) = SocialPilot.shareVideoToTarget(this, uri, target)
        val full = if (name.isNotBlank()) "$name — $msg" else msg
        Toast.makeText(this, full, Toast.LENGTH_LONG).show()
        JarvisService.speakAlert?.invoke(msg)
        JarvisService.log?.invoke(full)
        if (ok) finish() else statusTv.text = full
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_VIDEO) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                shareAndFinish(uri, "")
            } else {
                statusTv.text = "Video select nahi hui — dubara try karne ke liye button dabayein."
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_VIDEO_PERM) {
            if (SocialPilot.hasVideoReadPermission(this)) {
                tryAutoLatestOrAskPerm()
            } else {
                statusTv.text = "Permission skip ki gayi — upar 'Gallery se Video Chuno' dabao (bina permission ke kaam karta hai!)."
            }
        }
    }
}
