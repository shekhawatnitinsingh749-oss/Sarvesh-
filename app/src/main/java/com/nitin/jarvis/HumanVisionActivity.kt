package com.nitin.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

// Respectful Opt-In "Mirror Eye / Human Look" front-camera check-in:
// - NEVER spies silently in background; only opens when user explicitly launches it.
// - Zero photos saved to disk — single frame captured in memory and discarded immediately.
// - Online (with optional Gemini API key): genuinely observes activity ("khana kha rahe ho", "padh rahe ho", etc.)
//   and greets warmly like a real human PA.
// - Offline / no API key: reads real room brightness + delivers warm check-in + pending Email/Apna/WorkIndia alerts.
class HumanVisionActivity : Activity(), TextToSpeech.OnInitListener {
    companion object {
        private const val REQ_CAM = 92
    }

    private lateinit var textureView: TextureView
    private lateinit var statusTv: TextView
    private lateinit var replyTv: TextView
    private lateinit var digestTv: TextView
    private lateinit var lookBtn: Button
    private lateinit var progressBar: ProgressBar

    private var camDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var analyzing = false
    private var autoSnapPending = false
    private val mainH = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = UiTheme.dp(this, v)
    private val p by lazy { getSharedPreferences("j", MODE_PRIVATE) }
    private fun effLang(): String = p.getString("lang", "hinglish") ?: "hinglish"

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

        autoSnapPending = intent.getBooleanExtra("autoSnap", false)
        tts = TextToSpeech(this, this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(UiTheme.BG) }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(UiTheme.CARD); setPadding(dp(12), dp(10), dp(14), dp(10))
        }
        top.addView(FrameLayout(this).apply {
            background = UiTheme.round(this@HumanVisionActivity, UiTheme.SOFT_RED, 18)
            addView(UiTheme.iconView(this@HumanVisionActivity, R.drawable.ic_back, UiTheme.RED, 19), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val tc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        TextView(this).apply { text = "Human Look & Check-In"; textSize = 16f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD; tc.addView(this) }
        TextView(this).apply { text = "Opt-in Front Camera • Zero Disk Save • Private"; textSize = 10f; setTextColor(UiTheme.MUTED); tc.addView(this) }
        top.addView(tc, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(top, LinearLayout.LayoutParams(-1, -2))
        root.addView(View(this).apply { setBackgroundColor(UiTheme.BORDER) }, LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(24)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Live Mirror Preview Card
        val previewCard = FrameLayout(this).apply {
            background = UiTheme.round(this@HumanVisionActivity, UiTheme.CARD, 22, UiTheme.RED, 1)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        textureView = TextureView(this)
        previewCard.addView(textureView, FrameLayout.LayoutParams(-1, dp(290)))
        statusTv = TextView(this).apply {
            text = "Starting front camera…"
            textSize = 11f; typeface = Typeface.DEFAULT_BOLD; setTextColor(UiTheme.WHITE)
            background = UiTheme.round(this@HumanVisionActivity, 0xAA26161A.toInt(), 12)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        previewCard.addView(statusTv, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(10) })
        progressBar = ProgressBar(this).apply { visibility = View.GONE }
        previewCard.addView(progressBar, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
        body.addView(previewCard, LinearLayout.LayoutParams(-1, dp(302)))

        // Human Reply Speech Card
        val rCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiTheme.round(this@HumanVisionActivity, UiTheme.CARD, 18, UiTheme.BORDER, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        TextView(this).apply { text = "SARVESH"; textSize = 9.5f; setTextColor(UiTheme.RED); typeface = Typeface.DEFAULT_BOLD; rCard.addView(this) }
        replyTv = TextView(this).apply {
            text = DailyBrief.buildUnlockGreeting(this@HumanVisionActivity, effLang())
            textSize = 14f; setTextColor(UiTheme.INK); setLineSpacing(0f, 1.2f)
            rCard.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        body.addView(rCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Action Button
        lookBtn = Button(this).apply {
            text = "Dekho Main Kya Kar Raha Hoon"
            isAllCaps = false; textSize = 13.5f; setTextColor(UiTheme.WHITE)
            background = UiTheme.gradientRound(this@HumanVisionActivity, UiTheme.RED_LIGHT, UiTheme.RED_DARK, 14)
            setOnClickListener { captureAndReact() }
        }
        body.addView(lookBtn, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })

        // Unread Email / Apna / WorkIndia pill card
        digestTv = TextView(this).apply {
            val eCnt = DailyBrief.unseenCount(this@HumanVisionActivity, "email")
            val jCnt = DailyBrief.unseenCount(this@HumanVisionActivity, "job")
            text = "Unread Alerts:  Emails: $eCnt  •  Jobs (Apna/WorkIndia/Naukri): $jCnt  •  Tap to read brief"
            textSize = 11.5f; setTextColor(UiTheme.RED); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = UiTheme.round(this@HumanVisionActivity, UiTheme.SOFT_RED, 12)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener {
                val (s, d) = DailyBrief.formatDigest(this@HumanVisionActivity, null, effLang())
                replyTv.text = if (d.isNotBlank()) "$s\n\n$d" else s
                speak(s)
            }
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }

        // Quick human reply chips
        TextView(this).apply {
            text = "Ya seedha bata do kya kar rahe ho:"
            textSize = 11.5f; setTextColor(UiTheme.MUTED); typeface = Typeface.DEFAULT_BOLD
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) })
        }
        val chips = listOf(
            "Khana kha raha hoon",
            "Padh raha hoon",
            "Thak gaya hoon",
            "Bore ho raha hoon",
            "Office mein hoon"
        )
        val rowScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (txt in chips) {
            chipRow.addView(TextView(this).apply {
                text = txt; textSize = 11.5f; setTextColor(UiTheme.INK); typeface = Typeface.DEFAULT_BOLD
                background = UiTheme.round(this@HumanVisionActivity, UiTheme.CARD, 16, UiTheme.BORDER, 1)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener {
                    val ans = DailyBrief.humanCheckInReply(txt, MemoryStore.getUserName(this@HumanVisionActivity), effLang())
                        ?: "Samajh gaya sir!"
                    replyTv.text = ans
                    speak(ans)
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        rowScroll.addView(chipRow)
        body.addView(rowScroll)

        TextView(this).apply {
            text = "Privacy & Honesty: Camera sirf jab aap yeh screen kholenge tabhi chalta hai, photo memory se turant delete ho jati hai. 'Khana kha rahe ho / padh rahe ho' jaise scene detection ke liye Gemini API key + internet chahiye; offline mode mein lighting check aur warm PA brief milta hai."
            textSize = 10.5f; setTextColor(UiTheme.MUTED)
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        setContentView(root)

        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    openFrontCamera()
                } else {
                    requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAM)
                }
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val lg = effLang()
            val want = if (lg == "hi") Locale("hi", "IN") else Locale("en", "IN")
            tts?.setLanguage(want)
            tts?.setSpeechRate(p.getFloat("rate", 1.0f))
            ttsReady = true
            if (!autoSnapPending) speak(replyTv.text.toString())
        }
    }

    private fun speak(t: String) {
        if (!ttsReady || t.isBlank()) return
        try { tts?.speak(Brain.spoken(t), TextToSpeech.QUEUE_FLUSH, null, "human_look") } catch (_: Exception) {}
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAM && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            openFrontCamera()
        } else {
            statusTv.text = "Camera permission denied — quick check-in buttons use karein."
        }
    }

    private fun startBg() {
        if (bgThread == null) {
            bgThread = HandlerThread("HumanCam").apply { start() }
            bgHandler = Handler(bgThread!!.looper)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openFrontCamera() {
        startBg()
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val frontId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            } ?: cm.cameraIdList.firstOrNull()
            if (frontId == null) {
                statusTv.text = "Camera nahi mila"
                return
            }
            cm.openCamera(frontId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    camDevice = camera
                    startPreview(camera)
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); camDevice = null }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close(); camDevice = null
                    mainH.post { statusTv.text = "Camera error ($error)" }
                }
            }, bgHandler)
        } catch (e: Exception) {
            statusTv.text = "Camera open fail: ${e.message ?: "error"}"
        }
    }

    @Suppress("DEPRECATION")
    private fun startPreview(camera: CameraDevice) {
        try {
            val st = textureView.surfaceTexture ?: return
            st.setDefaultBufferSize(640, 480)
            val surface = Surface(st)
            val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
            }
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    try {
                        session.setRepeatingRequest(req.build(), null, bgHandler)
                        mainH.post {
                            statusTv.text = "Live mirror ready • Zero photo saved"
                            if (autoSnapPending) {
                                autoSnapPending = false
                                mainH.postDelayed({ captureAndReact() }, 1200L)
                            }
                        }
                    } catch (_: Exception) {}
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    mainH.post { statusTv.text = "Preview configure fail" }
                }
            }, bgHandler)
        } catch (_: Exception) {}
    }

    private fun avgBrightness(bmp: Bitmap): Int {
        var sum = 0L; var cnt = 0L
        for (y in 0 until bmp.height step 12) {
            for (x in 0 until bmp.width step 12) {
                val px = bmp.getPixel(x, y)
                sum += (Color.red(px) * 299 + Color.green(px) * 587 + Color.blue(px) * 114) / 1000
                cnt++
            }
        }
        return if (cnt == 0L) 128 else (sum / cnt).toInt()
    }

    private fun captureAndReact() {
        if (analyzing) return
        val bmp = try { textureView.getBitmap(512, 512) } catch (_: Exception) { null }
        if (bmp == null) {
            statusTv.text = "Camera frame ready nahi hua, 1 second baad dabao."
            return
        }
        analyzing = true
        progressBar.visibility = View.VISIBLE
        statusTv.text = "Dekh raha hoon…"

        val lum = avgBrightness(bmp)
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 72, bos)
        val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        bmp.recycle() // discarded immediately from memory; NEVER written to disk!

        val key = (p.getString("key", "") ?: "").filter { !it.isWhitespace() }
        val online = NetworkUtils.isOnline(this)
        val lg = effLang()
        val nm = MemoryStore.getUserName(this).ifBlank { "sir" }
        val brief = DailyBrief.buildUnlockGreeting(this, lg)

        Thread {
            val outText: String = if (online && key.isNotBlank()) {
                askGeminiVision(key, b64, nm, brief, lg)
                    ?: offlineLightReply(lum, nm, lg, "Cloud vision abhi busy hai.")
            } else {
                offlineLightReply(lum, nm, lg, if (!online) "Internet off hai." else "Settings mein Gemini API key nahi hai.")
            }
            mainH.post {
                analyzing = false
                progressBar.visibility = View.GONE
                statusTv.text = if (online && key.isNotBlank()) "Seen (not saved)" else "Offline light check (lum=$lum)"
                replyTv.text = outText
                speak(outText)
            }
        }.start()
    }

    private fun offlineLightReply(lum: Int, nm: String, lg: String, reason: String): String {
        val room = when {
            lum < 55 -> "thoda andhera lag raha hai"
            lum < 110 -> "dim lighting lag rahi hai"
            else -> "achi roshni hai"
        }
        val extra = if (lg == "hi") {
            "कैमरा में $room, $nm! $reason 'खाना खा रहे हो या पढ़ रहे हो' जैसा असली विज़न समझने के लिए Gemini API key + इंटरनेट चाहिए। नीचे टैप करके बताओ क्या कर रहे हो — और ${DailyBrief.unseenCount(this, "job")} जॉब अलर्ट व ${DailyBrief.unseenCount(this, "email")} ईमेल पेंडिंग हैं।"
        } else {
            "Samne $room, $nm! $reason 'Khana kha rahe ho ya padh rahe ho' jaise scene samajhne ke liye Gemini API key + internet chahiye (6 GB phone par offline vision heavy hota hai). Neeche tap karke batao kya kar rahe ho — ${DailyBrief.unseenCount(this, "email")} emails & ${DailyBrief.unseenCount(this, "job")} job alerts pending hain!"
        }
        return extra
    }

    private fun askGeminiVision(key: String, b64: String, nm: String, brief: String, lg: String): String? {
        val langRule = if (lg == "hi") "Shuddh simple Hindi (Devanagari) mein bolo." else "Warm natural Hinglish (Roman) mein bolo."
        val prompt = """Tum Sarvesh ho, $nm ke dost aur caring personal human assistant. Front camera ki is live photo ko dekho: kya user khana kha raha hai, chai/paani pi raha hai, padh raha hai, kaam kar raha hai, smile kar raha hai, thaka lag raha hai, ya sirf phone dekh raha hai? $langRule
Bilkul insano ki tarah 1-2 chhote warm vaakya mein react karo aur pyaar se pucho. Agar photo dhundhli ya dark ho to andaza mat lagao, politely puch lo. Agar relevant ho to halka zikr kar do ki unke notifications ready hain: $brief"""

        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 180))

        val attempted = HashSet<String>()
        fun tryVision(model: String): String? {
            attempted.add(model)
            return try {
                val c = URL("${GeminiModels.BASE_URL}/models/$model:generateContent").openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true
                c.connectTimeout = 6000; c.readTimeout = 14000
                c.setRequestProperty("x-goog-api-key", key)
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = c.responseCode
                val resp = (if (code < 300) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
                c.disconnect()
                if (code in 200..299) {
                    val txt = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")?.trim().orEmpty()
                    if (txt.isNotBlank()) {
                        GeminiModels.rememberSuccess(key, model)
                        return txt
                    }
                }
                null
            } catch (_: Exception) { null }
        }
        for (model in GeminiModels.getCandidates(key).take(3)) {
            tryVision(model)?.let { return it }
        }
        for (model in GeminiModels.discoverModels(key).filter { it !in attempted }.take(2)) {
            tryVision(model)?.let { return it }
        }
        return null
    }

    override fun onPause() {
        try { captureSession?.close(); captureSession = null } catch (_: Exception) {}
        try { camDevice?.close(); camDevice = null } catch (_: Exception) {}
        bgThread?.quitSafely()
        bgThread = null
        bgHandler = null
        super.onPause()
    }

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}
