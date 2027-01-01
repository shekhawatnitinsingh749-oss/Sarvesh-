package com.nitin.jarvis

import android.app.*
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.*
import android.speech.*
import android.speech.tts.TextToSpeech
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class JarvisService : Service(), TextToSpeech.OnInitListener {
    companion object {
        @Volatile var log: ((String) -> Unit)? = null
        // 0 = idle, 1 = listening, 2 = thinking, 3 = speaking
        @Volatile var state: ((Int) -> Unit)? = null
        @Volatile var rms: ((Float) -> Unit)? = null
        @Volatile var partial: ((String) -> Unit)? = null
        @Volatile var speakAlert: ((String) -> Unit)? = null
        @Volatile var announceVip: ((sender: String, appLabel: String, message: String) -> Unit)? = null
        @Volatile var inst: JarvisService? = null
    }

    private val h = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private lateinit var btRouter: BluetoothMicRouter
    private var commandMode = false
    private var commandModeUntil = 0L
    private var busy = false
    private var wake = false
    private var always = false
    private var mediaGuard = true
    private var voiceMode = false
    private var paused = false
    private var mediaPaused = false
    private var muted = false
    private var mutedStreams: List<Int> = emptyList()
    private var lastSaid = ""
    private var convoUntil = 0L
    private var errCount = 0
    private var recLang: String? = null
    private var ttsReady = false
    private var pendingTalk = false
    private var appliedVoiceSig = ""
    private val hist = JSONArray()
    private var autoRunnable: Runnable? = null
    private var mediaCheckRunnable: Runnable? = null
    private var autoAnswering = false
    private var userAnswered = false
    private var ringNum: String? = null

    // Battery alert anti-spam latches (reset on unplug / level change)
    private var alertedTargetPct = -1
    private var alertedFull = false
    private var alertedLow = false

    private val wakeRx = Regex("(sarvesh|sarwesh|servesh|sarvesha|sarvash|सर्वेश|सरवेश|सर्वेस|jarvis|जार्विस)", RegexOption.IGNORE_CASE)

    private fun isCommandActive(): Boolean {
        if (commandMode && System.currentTimeMillis() > commandModeUntil) {
            commandMode = false
        }
        return commandMode
    }

    private fun keepListening() = (wake || always || voiceMode) && !paused
    private fun st(n: Int) { h.post { state?.invoke(n) } }
    private fun prefs() = getSharedPreferences("j", MODE_PRIVATE)
    private fun effLang(): String {
        val l = prefs().getString("lang", "hi") ?: "hi"
        return if (l == "hi" && prefs().getBoolean("hiMissing", false)) "hinglish" else l
    }

    private fun shouldYieldToMedia(): Boolean {
        val am = getSystemService(AUDIO_SERVICE) as? AudioManager
        val playing = try { am?.isMusicActive == true } catch (_: Exception) { false }
        val fgPkg = try {
            JarvisAccessibility.inst?.rootInActiveWindow?.packageName?.toString().orEmpty()
                .ifBlank { JarvisAccessibility.lastDumpPkg }
        } catch (_: Exception) {
            JarvisAccessibility.lastDumpPkg
        }
        return VoiceGate.shouldPauseBackgroundMic(
            isMusicActive = playing,
            foregroundPkg = fgPkg,
            mediaGuardEnabled = mediaGuard,
            commandMode = isCommandActive(),
            voiceMode = voiceMode
        )
    }

    private fun cancelMediaRecheck() {
        mediaCheckRunnable?.let { h.removeCallbacks(it) }
        mediaCheckRunnable = null
    }

    private fun pauseMicForMedia() {
        if (sr != null) killRec()
        if (::btRouter.isInitialized) btRouter.releaseBtAudio()
        setMute(false)
        st(0)
        if (!mediaPaused) {
            mediaPaused = true
        }
        cancelMediaRecheck()
        mediaCheckRunnable = Runnable {
            if (!keepListening() || busy || paused) {
                mediaPaused = false
                return@Runnable
            }
            if (shouldYieldToMedia()) {
                h.postDelayed(mediaCheckRunnable!!, 1500L)
            } else {
                mediaPaused = false
                if (ttsReady) listen()
            }
        }
        h.postDelayed(mediaCheckRunnable!!, 1500L)
    }

    private fun toast(s: String) {
        h.post {
            Toast.makeText(this, s, Toast.LENGTH_LONG).show()
            log?.invoke(s)
        }
    }

    private fun note(s: String) { h.post { log?.invoke(s) } }

    private fun tone(kind: Int, ms: Int) {
        try { android.media.ToneGenerator(AudioManager.STREAM_ALARM, 60).startTone(kind, ms) } catch (_: Exception) {}
    }

    private fun beep() = tone(android.media.ToneGenerator.TONE_PROP_ACK, 150)
    private fun blip() = tone(android.media.ToneGenerator.TONE_PROP_BEEP, 90)

    private fun setMute(on: Boolean) {
        if (muted == on) return
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (on) {
            // Never mute system/notification streams during passive background wake mode or media playback.
            if (!voiceMode && !isCommandActive()) return
            mutedStreams = listOf(AudioManager.STREAM_SYSTEM)
            for (s in mutedStreams) try { am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0) } catch (_: Exception) {}
        } else {
            for (s in mutedStreams) try { am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0) } catch (_: Exception) {}
            mutedStreams = emptyList()
        }
        muted = on
    }

    private fun missedMsg(): String = (prefs().getString("msg", "") ?: "").ifBlank {
        "Namaste, main abhi call nahi utha sakta. Apna message ya kaam bata dijiye, main jaldi wapas call karunga."
    }

    @Suppress("DEPRECATION")
    private fun sendSms() {
        val n = ringNum ?: return
        try {
            val sm = if (Build.VERSION.SDK_INT >= 31) getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            sm.sendMultipartTextMessage(n, null, sm.divideMessage(missedMsg()), null, null)
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun unanswered() {
        autoAnswering = true
        sendSms()
        try {
            (getSystemService(TELECOM_SERVICE) as TelecomManager).acceptRingingCall()
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            am.isSpeakerphoneOn = true
            h.postDelayed({ tts.speak(missedMsg(), TextToSpeech.QUEUE_FLUSH, null, "m") }, 1200)
            h.postDelayed({ try { (getSystemService(TELECOM_SERVICE) as TelecomManager).endCall() } catch (_: Exception) {} }, 22000)
        } catch (_: Exception) {
            autoAnswering = false
            autoRunnable = null
        }
    }

    private val callRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getStringExtra(TelephonyManager.EXTRA_STATE)) {
                TelephonyManager.EXTRA_STATE_RINGING -> {
                    @Suppress("DEPRECATION")
                    i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.let { ringNum = it }
                    if (autoRunnable == null) {
                        userAnswered = false
                        val delayMs = if (prefs().getBoolean("away_mode", false)) 12000L else 20000L
                        autoRunnable = Runnable { unanswered() }
                        h.postDelayed(autoRunnable!!, delayMs)
                    }
                }
                TelephonyManager.EXTRA_STATE_OFFHOOK -> if (!autoAnswering) {
                    autoRunnable?.let { h.removeCallbacks(it) }
                    autoRunnable = null
                    userAnswered = true
                }
                TelephonyManager.EXTRA_STATE_IDLE -> {
                    val hadPending = autoRunnable != null
                    if (!autoAnswering) {
                        autoRunnable?.let { h.removeCallbacks(it) }
                        if (hadPending && !userAnswered) sendSms()
                    }
                    autoRunnable = null
                    autoAnswering = false
                    ringNum = null
                    userAnswered = false
                }
            }
        }
    }

    // Smart battery monitor: speaks & notifies at configured charge threshold (default 80%), 100%, and 20% low
    private val batteryRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = (level * 100) / scale
            val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val enabled = prefs().getBoolean("charge_alert_on", true)
            val targetPct = prefs().getInt("charge_alert_pct", 80).coerceIn(50, 100)
            val lowEnabled = prefs().getBoolean("low_battery_alert", true)

            if (!charging) {
                alertedTargetPct = -1
                alertedFull = false
                if (lowEnabled && pct <= 20 && !alertedLow) {
                    alertedLow = true
                    val msg = if (effLang() == "hi") "बैटरी $pct प्रतिशत बची है, चार्जर लगा लीजिए।"
                        else "Battery $pct percent bachi hai, charger laga lijiye."
                    Tasks.notify(c, "Low Battery ($pct%)", msg)
                    speakOneShot(msg)
                    note(msg)
                } else if (pct > 25) {
                    alertedLow = false
                }
                return
            }

            alertedLow = false
            if (!enabled) return

            if (pct >= 100 && !alertedFull) {
                alertedFull = true
                alertedTargetPct = targetPct
                val msg = if (effLang() == "hi") "आपका फोन 100 प्रतिशत पूरा चार्ज हो गया है! चार्जर निकाल सकते हैं।"
                    else "Aapka phone 100 percent full charge ho gaya hai! Charger nikal sakte hain."
                Tasks.notify(c, "Charge Complete (100%)", msg)
                speakOneShot(msg)
                note(msg)
            } else if (pct >= targetPct && targetPct < 100 && alertedTargetPct != targetPct) {
                alertedTargetPct = targetPct
                val msg = if (effLang() == "hi") "आपका फोन $pct प्रतिशत चार्ज हो गया है! बैटरी बचाने के लिए चार्जर निकाल सकते हैं।"
                    else "Aapka phone $pct percent charge ho gaya hai! Charger nikal sakte hain."
                Tasks.notify(c, "Phone Charged ($pct%)", msg)
                speakOneShot(msg)
                note(msg)
            }
        }
    }

    private var lastUnlockGreetAt = 0L

    // Human Companion + Anti-Theft Guard on unlock
    private val unlockRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action != Intent.ACTION_USER_PRESENT) return
            if (AntiTheftGuard.isGuardArmed(c)) {
                try {
                    val gi = Intent(c, SecurityGuardActivity::class.java)
                        .putExtra("mode", "check")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    val acc = JarvisAccessibility.inst
                    if (acc != null) acc.startActivity(gi) else c.startActivity(gi)
                } catch (_: Exception) {}
                val nm = c.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(NotificationChannel("guard_alert", "Sarvesh Anti-Theft Guard", NotificationManager.IMPORTANCE_HIGH))
                val pi = PendingIntent.getActivity(
                    c, 33, Intent(c, SecurityGuardActivity::class.java).putExtra("mode", "check"),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val gn = Notification.Builder(c, "guard_alert")
                    .setContentTitle("Sarvesh Anti-Theft Check")
                    .setContentText("Verifying owner face — tap to open check screen")
                    .setSmallIcon(android.R.drawable.ic_lock_lock)
                    .setFullScreenIntent(pi, true)
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build()
                nm.notify(2960, gn)
                return
            }
            if (!prefs().getBoolean("human_unlock_on", true)) return
            val now = System.currentTimeMillis()
            val cooldownMs = prefs().getInt("human_unlock_cooldown_min", 20).coerceIn(5, 180) * 60_000L
            val hasFreshAlert = DailyBrief.lastNewAlertAt(c) > lastUnlockGreetAt
            val minGap = if (hasFreshAlert) 5 * 60_000L else cooldownMs
            if (now - lastUnlockGreetAt < minGap) return
            lastUnlockGreetAt = now

            val greeting = DailyBrief.buildUnlockGreeting(c, effLang())
            note("Sarvesh: $greeting")
            postUnlockNotification(c, greeting)

            val am = c.getSystemService(AUDIO_SERVICE) as? AudioManager
            val normalRinger = am == null || am.ringerMode == AudioManager.RINGER_MODE_NORMAL
            if (prefs().getBoolean("human_speak_on_unlock", true) && normalRinger) {
                h.postDelayed({ speakOneShot(greeting) }, 900L)
            }
        }
    }

    private fun postUnlockNotification(c: Context, greeting: String) {
        try {
            val nm = c.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val ch = "human_pa"
            nm.createNotificationChannel(NotificationChannel(ch, "Sarvesh Human Greeting", NotificationManager.IMPORTANCE_HIGH))
            val openPi = PendingIntent.getActivity(
                c, 21, Intent(c, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val lookPi = PendingIntent.getActivity(
                c, 22, Intent(c, HumanVisionActivity::class.java).putExtra("autoSnap", true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val lookAct = Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(c, android.R.drawable.ic_menu_camera),
                "Dekho (Look)", lookPi
            ).build()
            val n = Notification.Builder(c, ch)
                .setContentTitle("Hello sir! — Sarvesh")
                .setContentText(greeting)
                .setStyle(Notification.BigTextStyle().bigText(greeting))
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(openPi)
                .addAction(lookAct)
                .setAutoCancel(true)
                .build()
            nm.notify(2950, n)
        } catch (_: Exception) {}
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        inst = this
        speakAlert = { msg -> speakOneShot(msg) }
        announceVip = { sender, appLabel, message -> announceVipMessage(sender, appLabel, message) }
        btRouter = BluetoothMicRouter(this) { routeLabel, isBt ->
            note(if (isBt) "Bluetooth mic connected: $routeLabel" else "Earphone off — $routeLabel par shift ho gaya!")
            if (!busy && keepListening()) {
                killRec()
                h.postDelayed({ if (!busy && keepListening()) listen() }, 380L)
            }
        }
        btRouter.start()
        val ch = "jarvis"
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(ch, "Sarvesh", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(
            this, 2, Intent(this, JarvisService::class.java).setAction("STOP"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopAct = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Band karo", stopPi
        ).build()
        val openPi = PendingIntent.getActivity(
            this, 3, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, ch)
            .setContentTitle("Sarvesh v${BuildConfig.VERSION_NAME} • Antigravity Mode")
            .setContentText("Agent Console • Game Auto-Play • Creator • Plugins • BT")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openPi)
            .addAction(stopAct)
            .build()
        startForeground(1, n)
        tts = TextToSpeech(this, this)
        val f = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(callRx, f, Context.RECEIVER_EXPORTED) else registerReceiver(callRx, f)
        val bf = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(batteryRx, bf, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(batteryRx, bf)
        val uf = IntentFilter(Intent.ACTION_USER_PRESENT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlockRx, uf, Context.RECEIVER_EXPORTED) else registerReceiver(unlockRx, uf)
        // Warm launcher app list in background so "open_app" is instant
        Thread { Match.warmApps(this) }.start()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        wake = prefs().getBoolean("wake", false)
        always = prefs().getBoolean("always", false)
        mediaGuard = prefs().getBoolean("media_guard", true)
        val k = SecureVault.getApiKey(this)
        val mode = NetworkUtils.brainMode(this)
        if (mode != NetworkUtils.MODE_OFFLINE && k.isNotBlank() && NetworkUtils.isOnline(this)) {
            Thread { Brain.warm(k) }.start()
        }
        when (i?.action) {
            "STOP" -> {
                AppWatch.stop()
                cancelMediaRecheck()
                killRec(); setMute(false); st(0)
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                return START_NOT_STICKY
            }
            "REFRESH_AUDIO" -> {
                if (::btRouter.isInitialized && !shouldYieldToMedia()) btRouter.syncRoute(notify = true)
            }
            "REFRESH_VOICE" -> {
                if (ttsReady) applyVoice(force = true)
            }
            "VOICE_ON" -> {
                voiceMode = true; commandMode = false; commandModeUntil = 0L; errCount = 0; paused = false
                if (ttsReady) { busy = false; listen() } else pendingTalk = true
            }
            "VOICE_OFF" -> {
                voiceMode = false; pendingTalk = false
                sr?.cancel(); st(0)
                if (keepListening() && ttsReady) listen() else setMute(false)
            }
            "INTERRUPT" -> {
                try { tts.stop() } catch (_: Exception) {}
                busy = false; paused = false; errCount = 0
                commandMode = true; commandModeUntil = System.currentTimeMillis() + 10_000L
                if (ttsReady) listen()
            }
            "PAUSE_TOGGLE" -> {
                paused = !paused
                if (paused) { cancelMediaRecheck(); sr?.cancel(); setMute(false); st(0) }
                else if (keepListening() && ttsReady) listen()
            }
            "TALK" -> {
                commandMode = true; commandModeUntil = System.currentTimeMillis() + 10_000L
                errCount = 0; paused = false
                if (ttsReady) listen() else pendingTalk = true
            }
            "TEXT" -> {
                val q = i.getStringExtra("q") ?: ""
                if (q.isNotBlank() && !busy) ask(q)
            }
            else -> {
                errCount = 0; paused = false
                if (keepListening() && ttsReady) listen()
            }
        }
        return START_STICKY
    }

    // Cached voice application using shared VoicePresets (pitch, speed, male/offline preference!)
    private fun applyVoice(force: Boolean = false) {
        val lg = prefs().getString("lang", "hi") ?: "hi"
        val saved = prefs().getString("voice_$lg", "") ?: ""
        val rate = VoicePresets.savedRate(this)
        val pitch = VoicePresets.savedPitch(this)
        val presetId = VoicePresets.savedPresetId(this)
        val sig = "$lg|$saved|$rate|$pitch|$presetId"
        if (!force && sig == appliedVoiceSig) return
        appliedVoiceSig = sig
        VoicePresets.applyTts(this, tts)
    }

    private fun announceVipMessage(sender: String, appLabel: String, message: String) {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sarvesh:vip")
        try { wl.acquire(18_000L) } catch (_: Exception) {}
        val text = VipAlerts.buildAnnouncement(sender, appLabel, message, effLang())
        val shouldListen = prefs().getBoolean("vip_listen_reply", true)
        h.post {
            if (!ttsReady) return@post
            try {
                tts.setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            } catch (_: Exception) {}
            say(text) {
                try {
                    tts.setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                } catch (_: Exception) {}
                if (shouldListen) {
                    commandMode = true
                    commandModeUntil = System.currentTimeMillis() + 12_000L
                    paused = false
                    convoUntil = System.currentTimeMillis() + 12_000L
                    h.postDelayed({ listen() }, 140L)
                } else {
                    resume(openFollowUp = false)
                }
            }
        }
    }

    override fun onInit(s: Int) {
        if (s == TextToSpeech.SUCCESS) {
            applyVoice(force = true)
            ttsReady = true
            if (pendingTalk || keepListening()) { pendingTalk = false; listen() }
        }
    }

    private fun resume(fast: Boolean = false, openFollowUp: Boolean = false) {
        convoUntil = if (openFollowUp) System.currentTimeMillis() + 8_000L else 0L
        if (keepListening()) {
            if (shouldYieldToMedia()) {
                pauseMicForMedia()
                return
            }
            st(1)
            h.postDelayed({ listen() }, if (fast) 70L else 180L)
        } else {
            if (::btRouter.isInitialized) btRouter.releaseBtAudio()
            setMute(false)
            st(0)
        }
    }

    private fun speakOneShot(t: String) {
        if (!ttsReady || busy) return
        h.post {
            applyVoice()
            try { tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "alert") } catch (_: Exception) {}
        }
    }

    private fun say(t: String, after: () -> Unit = { resume(openFollowUp = VoiceGate.shouldOpenFollowUp(t, false, false)) }) {
        sr?.cancel()
        setMute(false)
        lastSaid = t
        st(3)
        applyVoice()
        tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(u: String?) {}
            @Deprecated("Deprecated in Java")
            override fun onError(u: String?) { h.post(after) }
            override fun onDone(u: String?) { h.post(after) }
        })
        val r = tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "u")
        if (r != TextToSpeech.SUCCESS) toast("Voice output fail hui")
    }

    private fun killRec() {
        try { sr?.destroy() } catch (_: Exception) {}
        sr = null
    }

    private var forceOfflineRetry = false
    private var lastPartialText = ""

    private val recListener = object : RecognitionListener {
        override fun onResults(r: Bundle?) {
            errCount = 0
            forceOfflineRetry = false
            val list = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
            val inFollowUp = System.currentTimeMillis() < convoUntil
            val strictWake = !isCommandActive() && !voiceMode && !inFollowUp && !always
            val best = VoiceFix.pickBestCandidate(list, wakeRx, strictWake = strictWake)
            val t = best.ifBlank { lastPartialText.trim() }
            lastPartialText = ""
            h.post { partial?.invoke(t) }
            handle(t)
        }

        override fun onPartialResults(p: Bundle?) {
            val pt = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
            if (pt.isNotBlank()) {
                val norm = VoiceFix.normalize(pt)
                lastPartialText = norm
                h.post { partial?.invoke(norm) }
            }
        }

        override fun onRmsChanged(v: Float) {
            val norm = ((v + 2f) / 12f).coerceIn(0f, 1f)
            rms?.invoke(norm)
        }

        override fun onError(e: Int) {
            val rescued = lastPartialText.trim()
            lastPartialText = ""
            if (!busy && rescued.length >= 2 && (e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || e == SpeechRecognizer.ERROR_NO_MATCH)) {
                errCount = 0
                h.post { partial?.invoke(rescued) }
                handle(rescued)
                return
            }
            if (e != 6 && e != 7) {
                errCount++
                if (errCount <= 2) note("\u26A0 Mic dikkat ($e), dobara koshish kar raha hoon")
                if (e == 11 || e == 5 || e == 8 || e == 12 || e == 13) killRec()
                if (errCount >= 6) {
                    paused = true; commandMode = false; commandModeUntil = 0L
                    setMute(false); st(0)
                    note("\u26A0 Mic busy hai. Screen recorder ya dusra assistant band karo, phir dobara chalu karo.")
                    return
                }
            }
            if (e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
                forceOfflineRetry = true
            }
            if (e == 12 || e == 13) recLang = "en-IN"
            // Never allow commandMode to linger forever across timeouts or errors!
            val stillCmd = isCommandActive() && (e == 6 || e == 7)
            if (!stillCmd) {
                commandMode = false
                commandModeUntil = 0L
            }
            if (keepListening()) {
                if (shouldYieldToMedia()) {
                    commandMode = false
                    commandModeUntil = 0L
                    pauseMicForMedia()
                    return
                }
                var d = if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 450L else 120L
                if (e == 11 || e == 5 || e == 12 || e == 13) d = minOf(2400L, 450L * maxOf(1, errCount))
                h.postDelayed({ if (!busy) listen() }, d)
            } else if (e == SpeechRecognizer.ERROR_NETWORK && errCount == 1) {
                h.postDelayed({ if (!busy) listen() }, 140L)
            } else {
                commandMode = false
                commandModeUntil = 0L
                if (::btRouter.isInitialized) btRouter.releaseBtAudio()
                setMute(false); st(0)
                if (e == 6 || e == 7) note("Kuch suna nahi, dobara boliye.")
            }
        }

        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() { errCount = 0; if (voiceMode || isCommandActive()) blip() }
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() { rms?.invoke(0f) }
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    private fun listen() {
        if (busy || paused) return
        h.post {
            if (busy || paused) return@post
            // Stop immediately during Instagram Reels / YouTube / Spotify / video playback so audio never mutes!
            if (shouldYieldToMedia()) {
                pauseMicForMedia()
                return@post
            }
            cancelMediaRecheck()
            mediaPaused = false
            lastPartialText = ""
            st(1)
            setMute(true)
            if (::btRouter.isInitialized) btRouter.syncRoute(notify = false)
            if (sr != null) { try { sr?.cancel() } catch (_: Exception) { killRec() } }
            if (sr == null) {
                sr = SpeechRecognizer.createSpeechRecognizer(this)
                sr?.setRecognitionListener(recListener)
            }
            val code = recLang ?: (if (prefs().getString("lang", "hi") == "en") "en-IN" else "hi-IN")
            val preferOffline = forceOfflineRetry || NetworkUtils.brainMode(this) == NetworkUtils.MODE_OFFLINE || !NetworkUtils.isOnline(this)
            try {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, code)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 850L)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 600L)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 650L)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                if (Build.VERSION.SDK_INT >= 33) {
                    intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, VoiceFix.biasStrings)
                }
                sr?.startListening(intent)
            } catch (_: Exception) {
                killRec()
                h.postDelayed({ listen() }, 320L)
            }
        }
    }

    private fun handle(text: String) {
        if (text.isBlank()) { if (keepListening()) listen(); return }
        if (lastSaid.isNotBlank() && text.trim().equals(lastSaid.trim(), true)) {
            lastSaid = ""
            if (keepListening()) listen()
            return
        }
        val cmdActive = isCommandActive()
        val inFollowUp = System.currentTimeMillis() < convoUntil
        val gate = VoiceGate.evaluateUtterance(
            rawText = text,
            commandMode = cmdActive,
            voiceMode = voiceMode,
            inFollowUp = inFollowUp,
            alwaysAllowNoWake = always
        )
        if (!gate.accepted) {
            if (keepListening()) listen()
            return
        }
        commandMode = false
        commandModeUntil = 0L
        convoUntil = 0L
        if (gate.bareWake) {
            wakeScreen()
            commandMode = true
            commandModeUntil = System.currentTimeMillis() + 10_000L
            val reply = if (effLang() == "hi") "जी, बोलिए" else "Ji, boliye"
            say(reply) {
                commandMode = true
                commandModeUntil = System.currentTimeMillis() + 10_000L
                convoUntil = System.currentTimeMillis() + 8_000L
                h.postDelayed({ listen() }, 120L)
            }
            return
        }
        if (!cmdActive && !voiceMode && !inFollowUp) wakeScreen()
        note("Aapne kaha: ${gate.command}")
        ask(gate.command)
    }

    private fun wakeScreen() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        @Suppress("DEPRECATION")
        val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "sarvesh:wake")
        wl.acquire(10000)
    }

    private fun ask(q: String) {
        busy = true
        st(2)
        val lg = effLang()
        val noPending = Pending.draft == null && Pending.action == null && VipAlerts.pending == null
        val pluginMatch = if (noPending) PluginManager.matchTrigger(PluginManager.list(this), q) else null
        val ruleAct = if (noPending && pluginMatch == null) SelfConfig.matchRule(this, q) else null
        val steps = if (ruleAct != null) Workflows.splitChainedCommand(ruleAct, splitOnAur = true) else listOf(q)
        Thread {
            if (pluginMatch != null) {
                val (sayText, det) = PluginManager.execute(this, pluginMatch.plugin, pluginMatch.query, lg)
                h.post {
                    if (det.isNotBlank()) note(det)
                    busy = false
                    note("Sarvesh: $sayText")
                    say(Brain.spoken(sayText))
                }
                return@Thread
            }
            if (ruleAct != null && steps.size > 1) {
                val allResults = ArrayList<String>()
                var selfChanged = false
                for (stepQ in steps) {
                    val parsed = Local.parse(stepQ, effLang(), MemoryStore.getUserName(this), defaultMsgChannel = prefs().getString("default_msg_channel", "whatsapp") ?: "whatsapp")
                        ?: try { Brain.respond(this, hist, stepQ, effLang()) { toast(it) } } catch (_: Exception) { JSONObject().put("say", "Kuch gadbad ho gayi.") }
                    val acts = parsed.optJSONArray("actions")
                    if (acts != null && acts.length() > 0) {
                        h.post { wakeScreen() }
                        for (i in 0 until acts.length()) {
                            val ao = acts.getJSONObject(i)
                            if (ao.optString("type") == "self_setting" || ao.optString("type") == "voice_preset" || ao.optString("type") == "voice_pitch") selfChanged = true
                            val r = Actions.run(this, ao, effLang())
                            allResults.add(r)
                        }
                    } else {
                        parsed.optString("say").takeIf { it.isNotBlank() }?.let { allResults.add("=$it") }
                    }
                }
                h.post {
                    if (selfChanged) applyVoice(force = true)
                    val okSay = if (effLang() == "hi") "रूल चला दिया" else "Rule chala diya"
                    val (sayText, det) = Actions.sayAndDetail(allResults, okSay)
                    if (det.isNotBlank()) note(det)
                    busy = false
                    note("Sarvesh: $sayText")
                    say(Brain.spoken(sayText))
                }
                return@Thread
            }

            val effQ = steps.firstOrNull() ?: q
            val out = try {
                Brain.respond(this, hist, effQ, lg) { toast(it) }
            } catch (e: Exception) {
                toast("Error: ${e.message}")
                JSONObject().put("say", "Kuch gadbad ho gayi.")
            }
            val bgResults = HashMap<Int, String>()
            val outActs = out.optJSONArray("actions")
            if (outActs != null) {
                for (i in 0 until outActs.length()) {
                    val ao = outActs.getJSONObject(i)
                    val tp = ao.optString("type")
                    if ((tp == "generate_image" && ao.optString("engine") == "nano_banana") || tp == "web_research" || tp == "read_url") {
                        bgResults[i] = Actions.run(this, ao, effLang())
                    }
                }
            }
            h.post {
                val results = ArrayList<String>()
                var selfChanged = false
                val acts = out.optJSONArray("actions")
                if (acts != null && acts.length() > 0) wakeScreen()
                if (acts != null) for (i in 0 until acts.length()) {
                    val ao = acts.getJSONObject(i)
                    val tp = ao.optString("type")
                    if (tp == "self_setting" || tp == "voice_preset" || tp == "voice_pitch") selfChanged = true
                    if (tp == "bt_mic" && ::btRouter.isInitialized) btRouter.syncRoute(notify = true)
                    results.add(bgResults[i] ?: Actions.run(this, ao, effLang()))
                }
                if (selfChanged) applyVoice(force = true)
                val okSay = if (effLang() == "hi") "ठीक है" else "Ho gaya"
                val (sayText, det) = Actions.sayAndDetail(results, out.optString("say", okSay), out.optString("detail"))
                if (det.isNotBlank()) note(det)
                if (!out.optBoolean("local")) {
                    val keep = JSONObject(out.toString()); keep.remove("detail")
                    hist.put(JSONObject().put("role", "user").put("content", q))
                    hist.put(JSONObject().put("role", "assistant").put("content", keep.toString()))
                }
                busy = false
                val quiet = results.isNotEmpty() && results.all { it == "ok" }
                val needsFollowUp = results.any { it.startsWith("?") } || out.optBoolean("draft_prompt") ||
                    Pending.action != null || Pending.draft != null
                val openFollowUp = VoiceGate.shouldOpenFollowUp(sayText, needsFollowUp, Pending.action != null || Pending.draft != null)
                if (quiet) {
                    beep()
                    resume(fast = true, openFollowUp = false)
                } else if (needsFollowUp) {
                    note("Sarvesh: $sayText")
                    say(Brain.spoken(sayText)) {
                        commandMode = true
                        commandModeUntil = System.currentTimeMillis() + 12_000L
                        paused = false
                        convoUntil = System.currentTimeMillis() + 12_000L
                        h.postDelayed({ listen() }, 120L)
                    }
                } else {
                    note("Sarvesh: $sayText")
                    say(Brain.spoken(sayText)) { resume(openFollowUp = openFollowUp) }
                }
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            LlamaCppEngine.unloadShared()
        }
    }

    override fun onDestroy() {
        AppWatch.stop()
        cancelMediaRecheck()
        inst = null
        speakAlert = null
        announceVip = null
        if (::btRouter.isInitialized) btRouter.stop()
        try { unregisterReceiver(callRx) } catch (_: Exception) {}
        try { unregisterReceiver(batteryRx) } catch (_: Exception) {}
        try { unregisterReceiver(unlockRx) } catch (_: Exception) {}
        setMute(false); st(0); killRec(); tts.shutdown(); super.onDestroy()
    }
}
