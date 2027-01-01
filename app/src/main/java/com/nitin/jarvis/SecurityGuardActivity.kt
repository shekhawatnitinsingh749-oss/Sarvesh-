package com.nitin.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Transparent Anti-Theft Face Guard Activity:
// - mode="dashboard": setup PIN, enroll face (3 samples), trusted contact, GPS location, test siren, intruder photo log
// - mode="enroll": live front camera face enrollment using on-device FaceDetector
// - mode="check": visible unlock verification (matches owner -> closes; intruder -> photo + GPS + siren + SMS + PIN disarm!)
class SecurityGuardActivity : Activity() {
    companion object {
        private const val REQ_PERMS = 95
    }

    private var mode: String = "dashboard"
    private val mainH = Handler(Looper.getMainLooper())
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var camDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null

    private var textureView: TextureView? = null
    private var camStatusTv: TextView? = null
    private var checkBannerTv: TextView? = null
    private var pinInput: EditText? = null
    private var eventBox: LinearLayout? = null
    private var locTv: TextView? = null
    private var armedSw: Switch? = null
    private var faceBadgeTv: TextView? = null
    private var pinBadgeTv: TextView? = null

    private val enrollSamples = ArrayList<FloatArray>()
    private var checkStartedAt = 0L
    private var checkDone = false
    private var alarmTriggered = false
    private var checkRunnable: Runnable? = null

    private fun dp(v: Int) = UiTheme.dp(this, v)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        mode = intent.getStringExtra("mode") ?: "dashboard"
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = UiTheme.BG
        @Suppress("DEPRECATION")
        window.navigationBarColor = UiTheme.BG

        if (mode == "check") {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
            buildCheckUi()
        } else if (mode == "enroll") {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            buildEnrollUi()
        } else {
            buildDashboardUi()
        }
    }

    private fun makeHeader(title: String, sub: String, allowBack: Boolean): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD)
            setPadding(dp(12), dp(10), dp(14), dp(10))
            if (allowBack) {
                addView(FrameLayout(this@SecurityGuardActivity).apply {
                    background = UiTheme.round(this@SecurityGuardActivity, UiTheme.SOFT_RED, 18)
                    addView(UiTheme.iconView(this@SecurityGuardActivity, R.drawable.ic_back, UiTheme.RED, 19),
                        FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
                    setOnClickListener { finish() }
                }, LinearLayout.LayoutParams(dp(36), dp(36)))
            }
            val tc = LinearLayout(this@SecurityGuardActivity).apply { orientation = LinearLayout.VERTICAL }
            TextView(this@SecurityGuardActivity).apply {
                text = title; textSize = 16f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD
                tc.addView(this)
            }
            TextView(this@SecurityGuardActivity).apply {
                text = sub; textSize = 10f; setTextColor(UiTheme.MUTED)
                tc.addView(this)
            }
            addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = if (allowBack) dp(10) else dp(2) })
        }
    }

    private fun btn(label: String, bg: Int = UiTheme.SOFT_RED, fg: Int = UiTheme.RED, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(fg)
        background = UiTheme.round(this@SecurityGuardActivity, bg, 12)
        setPadding(dp(10), 0, dp(10), 0)
        setOnClickListener { onClick() }
    }

    private fun twoCol(parent: LinearLayout, b1: View, b2: View) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        r.addView(b1, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
        r.addView(b2, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun card(parent: LinearLayout): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.CARD, 18, UiTheme.BORDER, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
    }

    private fun applyInsets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
    }

    // ==================== DASHBOARD MODE ====================
    private fun buildDashboardUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }
        root.addView(makeHeader("Anti-Theft Face Guard", "Owner Face Check • Siren • Intruder Photo • GPS", true))
        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(28)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // 1. Arm / Status Card
        val cStatus = card(body)
        TextView(this).apply {
            text = "Protection Status"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            cStatus.addView(this)
        }
        val bRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        faceBadgeTv = TextView(this).apply {
            textSize = 11f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
            bRow.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(4) })
        }
        pinBadgeTv = TextView(this).apply {
            textSize = 11f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
            bRow.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
        }
        cStatus.addView(bRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val (swRow, sw) = UiTheme.switchRow(
            this,
            "Anti-Theft Unlock Guard",
            "Phone unlock hote hi front camera se face verify + alarm",
            AntiTheftGuard.isToggleOn(this)
        ) { checked ->
            if (checked && (!AntiTheftGuard.hasPin(this) || !AntiTheftGuard.hasEnrolledFace(this))) {
                armedSw?.isChecked = false
                Toast.makeText(this, "Pehle Owner PIN aur Apna Face Enroll karein!", Toast.LENGTH_LONG).show()
            } else {
                AntiTheftGuard.setArmed(this, checked)
                Toast.makeText(this, if (checked) "Anti-Theft Guard ARMED!" else "Guard Disarmed.", Toast.LENGTH_SHORT).show()
            }
        }
        armedSw = sw
        cStatus.addView(swRow)

        twoCol(cStatus,
            btn("Allow Cam / GPS / SMS", UiTheme.RED, UiTheme.WHITE) { requestAllGuardPerms() },
            btn("Test Guard Now", UiTheme.AMBER, UiTheme.WHITE) {
                if (!AntiTheftGuard.hasPin(this) || !AntiTheftGuard.hasEnrolledFace(this)) {
                    Toast.makeText(this, "Pehle PIN + Face enroll karo!", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(this, SecurityGuardActivity::class.java).putExtra("mode", "check"))
                }
            }
        )
        twoCol(cStatus,
            btn("Ring Siren Test", UiTheme.SOFT_RED, UiTheme.RED) {
                AntiTheftGuard.startSiren(this)
                Toast.makeText(this, "Siren chal raha hai! 'Stop Siren' dabao.", Toast.LENGTH_SHORT).show()
            },
            btn("Stop Siren", UiTheme.EMERALD, UiTheme.WHITE) {
                if (!AntiTheftGuard.hasPin(this)) {
                    AntiTheftGuard.stopSiren()
                    Toast.makeText(this, "Siren band.", Toast.LENGTH_SHORT).show()
                } else {
                    promptPinTo { AntiTheftGuard.stopSiren(); Toast.makeText(this, "Siren disarmed!", Toast.LENGTH_SHORT).show() }
                }
            }
        )

        // 2. Owner PIN & Face Enrollment Card
        val cFace = card(body)
        TextView(this).apply {
            text = "Owner Face & Disarm PIN"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            cFace.addView(this)
        }
        val pinEt = EditText(this).apply {
            hint = "Naya PIN (4-6 digits, siren band karne ke liye)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED); textSize = 13f
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.BG, 10, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            cFace.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        cFace.addView(btn("Save Owner PIN (SHA-256 Protected)", UiTheme.EMERALD, UiTheme.WHITE) {
            val v = pinEt.text.toString().trim()
            if (AntiTheftGuard.setPin(this, v)) {
                pinEt.setText("")
                refreshDashboard()
                Toast.makeText(this, "PIN securely save ho gaya!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "4 se 6 digits ka PIN daalein", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(6) })

        twoCol(cFace,
            btn("Enroll My Face (3 Pics)", UiTheme.RED, UiTheme.WHITE) {
                startActivity(Intent(this, SecurityGuardActivity::class.java).putExtra("mode", "enroll"))
            },
            btn("Clear Face Data") {
                AntiTheftGuard.clearFaceEnrollment(this)
                refreshDashboard()
                Toast.makeText(this, "Face data cleared & guard disarmed.", Toast.LENGTH_SHORT).show()
            }
        )

        val sensVals = listOf(0.65f, 0.72f, 0.80f)
        val curTh = AntiTheftGuard.getThreshold(this)
        val curIdx = sensVals.indices.minByOrNull { kotlin.math.abs(sensVals[it] - curTh) } ?: 1
        cFace.addView(TextView(this).apply {
            text = "Face match strictness"; textSize = 11f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, dp(4))
        })
        cFace.addView(UiTheme.segmentedPills(this, listOf("Relaxed", "Balanced", "Strict"), curIdx) { pos ->
            AntiTheftGuard.setThreshold(this, sensVals[pos])
        })

        val graceVals = listOf(3, 5, 8)
        val curGr = AntiTheftGuard.getGraceSeconds(this)
        cFace.addView(TextView(this).apply {
            text = "Check window before alarm"; textSize = 11f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, dp(4))
        })
        cFace.addView(UiTheme.segmentedPills(this, listOf("3 sec", "5 sec", "8 sec"), graceVals.indexOf(curGr).let { if (it < 0) 1 else it }) { pos ->
            AntiTheftGuard.setGraceSeconds(this, graceVals[pos])
        })

        // 3. Trusted Contact & Remote Locate SMS
        val cSms = card(body)
        TextView(this).apply {
            text = "Trusted Contact & Lost-Phone SMS"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            cSms.addView(this)
        }
        val numEt = EditText(this).apply {
            hint = "Trusted phone number (e.g. +919876543210)"
            inputType = InputType.TYPE_CLASS_PHONE
            setText(AntiTheftGuard.getTrustedContact(this@SecurityGuardActivity))
            setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED); textSize = 13f
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.BG, 10, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            cSms.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val kwEt = EditText(this).apply {
            hint = "Secret SMS keyword (default: SARVESH)"
            setText(AntiTheftGuard.getSecretKeyword(this@SecurityGuardActivity))
            setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED); textSize = 13f
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.BG, 10, UiTheme.BORDER, 1)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            cSms.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        cSms.addView(btn("Save Contact & Keyword", UiTheme.RED, UiTheme.WHITE) {
            AntiTheftGuard.setTrustedContact(this, numEt.text.toString())
            AntiTheftGuard.setSecretKeyword(this, kwEt.text.toString())
            Toast.makeText(this, "Emergency contact saved!", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(6) })

        cSms.addView(UiTheme.switchRow(this, "Auto-SMS Alert on Intruder", "Maps link + battery % trusted contact ko bheje", AntiTheftGuard.isSmsAlertEnabled(this)) {
            AntiTheftGuard.setSmsAlertEnabled(this, it)
        }.first)
        cSms.addView(UiTheme.switchRow(this, "Remote SMS Locate / Siren (Opt-in)", "Trusted number se '<KEY> LOCATE' ya 'SIREN' aane par", AntiTheftGuard.isRemoteSmsEnabled(this)) {
            AntiTheftGuard.setRemoteSmsEnabled(this, it)
        }.first)

        // 4. Current Location Card
        val cLoc = card(body)
        TextView(this).apply {
            text = "Current Phone Location"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            cLoc.addView(this)
        }
        locTv = TextView(this).apply {
            text = AntiTheftGuard.formatLocationText(this@SecurityGuardActivity, AntiTheftGuard.getBestLastLocation(this@SecurityGuardActivity))
            textSize = 12f; setTextColor(UiTheme.INK)
            cLoc.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        twoCol(cLoc,
            btn("Refresh GPS", UiTheme.EMERALD, UiTheme.WHITE) {
                locTv?.text = "GPS location le raha hoon…"
                AntiTheftGuard.requestFreshLocation(this) { loc ->
                    runOnUiThread { locTv?.text = AntiTheftGuard.formatLocationText(this, loc) }
                }
            },
            btn("Open in Maps") {
                val loc = AntiTheftGuard.getBestLastLocation(this)
                if (loc != null) {
                    val uri = Uri.parse(String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", loc.latitude, loc.longitude))
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } else {
                    Toast.makeText(this, "GPS location abhi nahi mili", Toast.LENGTH_SHORT).show()
                }
            }
        )

        // 5. Intruder Evidence Log
        val cLog = card(body)
        val lh = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        TextView(this).apply {
            text = "Intruder Evidence Log"; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
            lh.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        TextView(this).apply {
            text = "Clear"; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.RED)
            setOnClickListener {
                AntiTheftGuard.clearEvents(this@SecurityGuardActivity)
                refreshDashboard()
            }
            lh.addView(this)
        }
        cLog.addView(lh)
        eventBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cLog.addView(eventBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        // Honest Android transparency note
        TextView(this).apply {
            text = "Honesty & Privacy: Non-root Android 12–15 mein koi app secret background camera nahi chala sakta — isliye Guard visible front-camera check (green camera dot ke saath) karta hai. Offline FaceDetector casual snooping ke liye hai; real phone theft se poori suraksha ke liye phone ka Apna Lock Screen PIN/Fingerprint + Google Find My Device bhi ON rakhein."
            textSize = 10.5f; setTextColor(UiTheme.MUTED)
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        applyInsets(root)
        setContentView(root)
        refreshDashboard()
    }

    private fun refreshDashboard() {
        val faceOk = AntiTheftGuard.hasEnrolledFace(this)
        val pinOk = AntiTheftGuard.hasPin(this)
        faceBadgeTv?.apply {
            text = if (faceOk) "Face: ENROLLED ✓" else "Face: NOT SET"
            setTextColor(if (faceOk) UiTheme.EMERALD else UiTheme.RED)
            background = UiTheme.round(this@SecurityGuardActivity, if (faceOk) UiTheme.EMERALD_BG else UiTheme.SOFT_RED, 10)
        }
        pinBadgeTv?.apply {
            text = if (pinOk) "PIN: SET ✓" else "PIN: NOT SET"
            setTextColor(if (pinOk) UiTheme.EMERALD else UiTheme.RED)
            background = UiTheme.round(this@SecurityGuardActivity, if (pinOk) UiTheme.EMERALD_BG else UiTheme.SOFT_RED, 10)
        }
        armedSw?.isChecked = AntiTheftGuard.isGuardArmed(this)

        val box = eventBox ?: return
        box.removeAllViews()
        val evs = AntiTheftGuard.listEvents(this)
        if (evs.isEmpty()) {
            TextView(this).apply {
                text = "Abhi koi intruder event nahi hai. Safe!"; textSize = 12f; setTextColor(UiTheme.MUTED)
                box.addView(this)
            }
            return
        }
        val df = SimpleDateFormat("d MMM, h:mm:ss a", Locale.ENGLISH)
        for (ev in evs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = UiTheme.round(this@SecurityGuardActivity, UiTheme.BG, 12, UiTheme.BORDER, 1)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = UiTheme.round(this@SecurityGuardActivity, UiTheme.SOFT_RED, 8)
                val f = File(ev.photoPath)
                if (ev.photoPath.isNotBlank() && f.exists()) {
                    try { setImageBitmap(BitmapFactory.decodeFile(f.absolutePath)) } catch (_: Exception) {}
                }
            }
            row.addView(iv, LinearLayout.LayoutParams(dp(58), dp(72)))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            TextView(this).apply {
                text = "${ev.reason} (${df.format(Date(ev.ts))})"
                textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.INK)
                info.addView(this)
            }
            TextView(this).apply {
                val simTxt = if (ev.similarity < 0f) "No face" else String.format(Locale.US, "Match %.0f%%", ev.similarity * 100f)
                text = "$simTxt • Bat ${ev.batteryPct}% • SMS ${if (ev.smsSent) "Sent" else "Off/Fail"}"
                textSize = 10.5f; setTextColor(UiTheme.MUTED)
                info.addView(this)
            }
            if (ev.mapsUrl.isNotBlank()) {
                TextView(this).apply {
                    text = "Open Location on Google Maps ↗"
                    textSize = 11f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.RED)
                    setPadding(0, dp(4), 0, 0)
                    setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ev.mapsUrl))) }
                    info.addView(this)
                }
            }
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
    }

    private fun requestAllGuardPerms() {
        val perms = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS
        )
        requestPermissions(perms, REQ_PERMS)
    }

    private fun promptPinTo(onOk: () -> Unit) {
        val et = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "Enter Owner PIN"
        }
        AlertDialog.Builder(this)
            .setTitle("Owner PIN")
            .setView(et)
            .setPositiveButton("Verify") { _, _ ->
                if (AntiTheftGuard.checkPin(this, et.text.toString())) onOk()
                else Toast.makeText(this, "Galat PIN!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ==================== ENROLL MODE ====================
    private fun buildEnrollUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }
        root.addView(makeHeader("Enroll Owner Face", "Achhi roshni mein seedha camera dekhein (3 samples)", true))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(20)) }
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))

        val tv = TextureView(this)
        textureView = tv
        val frame = FrameLayout(this).apply {
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.CARD, 22, UiTheme.RED, 2)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            addView(tv, FrameLayout.LayoutParams(-1, dp(320)))
        }
        camStatusTv = TextView(this).apply {
            text = "Sample 0 / 3 • Starting camera…"; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiTheme.WHITE); background = UiTheme.round(this@SecurityGuardActivity, 0xAA26161A.toInt(), 12)
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }
        frame.addView(camStatusTv, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(10) })
        body.addView(frame, LinearLayout.LayoutParams(-1, dp(332)))

        body.addView(btn("Capture Face Sample (0 / 3)", UiTheme.RED, UiTheme.WHITE) {
            captureEnrollSample()
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })

        TextView(this).apply {
            text = "Privacy: Sirf normalized 272-number template phone ke andar save hota hai. Koi photo upload nahi hoti."
            textSize = 11f; setTextColor(UiTheme.MUTED); gravity = Gravity.CENTER
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        applyInsets(root)
        setContentView(root)
        setupCameraSurface()
    }

    private fun captureEnrollSample() {
        val bmp = try { textureView?.getBitmap(480, 480) } catch (_: Exception) { null } ?: run {
            Toast.makeText(this, "Camera ready nahi hua, 1 sec ruko.", Toast.LENGTH_SHORT).show()
            return
        }
        val (found, vec) = AntiTheftGuard.extractFaceDescriptor(bmp)
        bmp.recycle()
        if (!found || vec == null) {
            camStatusTv?.text = "Face detect nahi hua! Light badhao & seedha dekho."
            Toast.makeText(this, "Face clear nahi dikha — dobara try karo", Toast.LENGTH_SHORT).show()
            return
        }
        enrollSamples.add(vec)
        camStatusTv?.text = "Captured ${enrollSamples.size} / 3 ✓"
        if (enrollSamples.size >= 3) {
            val avg = AntiTheftGuard.averageVectors(enrollSamples)
            AntiTheftGuard.saveFaceVector(this, avg)
            Toast.makeText(this, "Owner face enrolled! Ab PIN set karke Guard ON karein.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    // ==================== UNLOCK CHECK MODE ====================
    private fun buildCheckUi() {
        checkStartedAt = System.currentTimeMillis()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }
        root.addView(makeHeader("Sarvesh Security Check", "Verifying owner face…", false))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(20)) }
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))

        checkBannerTv = TextView(this).apply {
            text = "Camera face check chal raha hai… (${AntiTheftGuard.getGraceSeconds(this@SecurityGuardActivity)}s)"
            textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.RED); gravity = Gravity.CENTER
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.SOFT_RED, 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            body.addView(this, LinearLayout.LayoutParams(-1, -2))
        }

        val tv = TextureView(this)
        textureView = tv
        val frame = FrameLayout(this).apply {
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.CARD, 22, UiTheme.RED, 2)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            addView(tv, FrameLayout.LayoutParams(-1, dp(250)))
        }
        camStatusTv = TextView(this).apply {
            text = "Scanning…"; textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD
            setTextColor(UiTheme.WHITE); background = UiTheme.round(this@SecurityGuardActivity, 0xAA26161A.toInt(), 12)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        frame.addView(camStatusTv, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(8) })
        body.addView(frame, LinearLayout.LayoutParams(-1, dp(262)).apply { topMargin = dp(10) })

        pinInput = EditText(this).apply {
            hint = "Owner PIN to Disarm"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            textSize = 18f; gravity = Gravity.CENTER; setTextColor(UiTheme.INK); setHintTextColor(UiTheme.MUTED)
            background = UiTheme.round(this@SecurityGuardActivity, UiTheme.CARD, 14, UiTheme.BORDER, 1)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        body.addView(btn("DISARM & STOP SIREN", UiTheme.EMERALD, UiTheme.WHITE) {
            val entered = pinInput?.text?.toString().orEmpty()
            if (AntiTheftGuard.checkPin(this, entered)) {
                checkDone = true
                checkRunnable?.let { mainH.removeCallbacks(it) }
                AntiTheftGuard.stopSiren()
                Toast.makeText(this, "Verified! Welcome back sir.", Toast.LENGTH_SHORT).show()
                finish()
            } else {
                pinInput?.setText("")
                checkBannerTv?.text = "⚠ GALAT PIN! Intruder Alert!"
                triggerIntruderAlarm("Wrong Disarm PIN", null, -1f)
            }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })

        applyInsets(root)
        setContentView(root)
        setupCameraSurface()
        startUnlockFaceLoop()
    }

    private fun startUnlockFaceLoop() {
        val graceMs = AntiTheftGuard.getGraceSeconds(this) * 1000L
        val r = object : Runnable {
            override fun run() {
                if (checkDone) return
                val elapsed = System.currentTimeMillis() - checkStartedAt
                val bmp = try { textureView?.getBitmap(420, 420) } catch (_: Exception) { null }
                if (bmp != null) {
                    val (matched, score) = AntiTheftGuard.compareWithOwner(this@SecurityGuardActivity, bmp)
                    if (matched) {
                        bmp.recycle()
                        checkDone = true
                        AntiTheftGuard.stopSiren()
                        checkBannerTv?.text = "Owner Verified ✓ Welcome back!"
                        checkBannerTv?.setTextColor(UiTheme.EMERALD)
                        camStatusTv?.text = String.format(Locale.US, "Match %.0f%%", score * 100f)
                        mainH.postDelayed({ finish() }, 650L)
                        return
                    }
                    val scoreLabel = if (score < 0f) "No face yet" else String.format(Locale.US, "Mismatch %.0f%%", score * 100f)
                    camStatusTv?.text = "$scoreLabel • ${(maxOf(0L, graceMs - elapsed) / 1000L)}s"

                    if (elapsed >= graceMs && !alarmTriggered) {
                        val reason = if (score < 0f) "Unlock without owner face" else "Unrecognized face (${String.format(Locale.US, "%.0f%%", score * 100f)})"
                        triggerIntruderAlarm(reason, bmp, score)
                        bmp.recycle()
                        return
                    }
                    bmp.recycle()
                } else if (elapsed >= graceMs + 2000L && !alarmTriggered) {
                    triggerIntruderAlarm("Camera blocked during unlock", null, -1f)
                    return
                }
                mainH.postDelayed(this, 700L)
            }
        }
        checkRunnable = r
        mainH.postDelayed(r, 1200L)
    }

    private fun triggerIntruderAlarm(reason: String, bmp: android.graphics.Bitmap?, sim: Float) {
        if (alarmTriggered) return
        alarmTriggered = true
        checkBannerTv?.text = "🚨 INTRUDER ALERT! Photo + GPS saved • Siren ON!"
        checkBannerTv?.setTextColor(UiTheme.WHITE)
        checkBannerTv?.background = UiTheme.round(this, UiTheme.RED, 14)
        AntiTheftGuard.startSiren(this)
        val snapCopy = bmp?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        AntiTheftGuard.recordIntruder(applicationContext, reason, snapCopy, sim) {
            snapCopy?.recycle()
        }
    }

    // ==================== CAMERA2 LIFECYCLE ====================
    private fun setupCameraSurface() {
        val tv = textureView ?: return
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    openFrontCamera()
                } else {
                    requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_PERMS)
                }
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (mode != "dashboard" && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openFrontCamera()
        } else if (mode == "dashboard") {
            refreshDashboard()
            Toast.makeText(this, "Permissions updated!", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openFrontCamera() {
        if (bgThread == null) {
            bgThread = HandlerThread("GuardCam").apply { start() }
            bgHandler = Handler(bgThread!!.looper)
        }
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val frontId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            } ?: cm.cameraIdList.firstOrNull() ?: return
            cm.openCamera(frontId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    camDevice = camera
                    startPreview(camera)
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); camDevice = null }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); camDevice = null }
            }, bgHandler)
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun startPreview(camera: CameraDevice) {
        try {
            val st = textureView?.surfaceTexture ?: return
            st.setDefaultBufferSize(480, 480)
            val surface = Surface(st)
            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(req.build(), null, bgHandler)
                        mainH.post {
                            if (mode == "enroll") camStatusTv?.text = "Ready! Sample ${enrollSamples.size} / 3"
                        }
                    } catch (_: Exception) {}
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {}
            }, bgHandler)
        } catch (_: Exception) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (mode == "check" && alarmTriggered && !checkDone) {
            Toast.makeText(this, "Siren band karne ke liye Owner PIN enter karein.", Toast.LENGTH_SHORT).show()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        if (mode == "dashboard") refreshDashboard()
    }

    override fun onPause() {
        checkRunnable?.let { mainH.removeCallbacks(it) }
        try { captureSession?.close(); captureSession = null } catch (_: Exception) {}
        try { camDevice?.close(); camDevice = null } catch (_: Exception) {}
        bgThread?.quitSafely()
        bgThread = null
        bgHandler = null
        super.onPause()
    }
}
