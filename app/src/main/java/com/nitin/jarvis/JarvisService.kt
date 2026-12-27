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
    }

    private val h = Handler(Looper.getMainLooper())
    private var sr: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private var commandMode = false
    private var busy = false
    private var wake = false
    private var always = false
    private var voiceMode = false
    private var paused = false
    private var muted = false
    private var mutedStreams: List<Int> = emptyList()
    private var lastSaid = ""
    private var convoUntil = 0L
    private var errCount = 0
    private var recLang: String? = null
    private var ttsReady = false
    private var pendingTalk = false
    private val hist = JSONArray()
    private var autoRunnable: Runnable? = null
    private var autoAnswering = false
    private var userAnswered = false
    private var ringNum: String? = null
    private val wakeRx = Regex("(sarvesh|sarwesh|servesh|sarvesha|sarvash|सर्वेश|सरवेश|सर्वेस|jarvis|जार्विस)", RegexOption.IGNORE_CASE)

    private fun keepListening() = (wake || always || voiceMode) && !paused
    private fun st(n: Int) { h.post { state?.invoke(n) } }
    private fun prefs() = getSharedPreferences("j", MODE_PRIVATE)
    private fun effLang(): String {
        val l = prefs().getString("lang", "hi") ?: "hi"
        return if (l == "hi" && prefs().getBoolean("hiMissing", false)) "hinglish" else l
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

    private fun beep() = tone(android.media.ToneGenerator.TONE_PROP_ACK, 160)
    private fun blip() = tone(android.media.ToneGenerator.TONE_PROP_BEEP, 110)

    private fun setMute(on: Boolean) {
        if (muted == on) return
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (on) {
            mutedStreams = if (voiceMode) {
                listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION)
            } else {
                listOf(AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION)
            }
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
                        autoRunnable = Runnable { unanswered() }
                        h.postDelayed(autoRunnable!!, 20000)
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

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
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
            .setContentTitle("Sarvesh v2.9 chalu hai")
            .setContentText("Offline + Voice mode ready • Band karne ke liye niche dabao")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openPi)
            .addAction(stopAct)
            .build()
        startForeground(1, n)
        tts = TextToSpeech(this, this)
        val f = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(callRx, f, Context.RECEIVER_EXPORTED) else registerReceiver(callRx, f)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        wake = prefs().getBoolean("wake", false)
        always = prefs().getBoolean("always", false)
        val k = prefs().getString("key", "") ?: ""
        val mode = NetworkUtils.brainMode(this)
        if (mode != NetworkUtils.MODE_OFFLINE && k.isNotBlank() && NetworkUtils.isOnline(this)) {
            Thread { Brain.warm(k) }.start()
        }
        when (i?.action) {
            "STOP" -> {
                killRec(); setMute(false); st(0)
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                return START_NOT_STICKY
            }
            "VOICE_ON" -> {
                voiceMode = true; commandMode = false; errCount = 0; paused = false
                if (ttsReady) { busy = false; listen() } else pendingTalk = true
            }
            "VOICE_OFF" -> {
                voiceMode = false; pendingTalk = false
                sr?.cancel(); st(0)
                if (keepListening() && ttsReady) listen() else setMute(false)
            }
            "TALK" -> {
                commandMode = true; errCount = 0; paused = false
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

    private fun voiceFor(lg: String): android.speech.tts.Voice? {
        val want = if (lg == "hi") "hi" else "en"
        return try {
            val vs = (tts.voices ?: emptySet<android.speech.tts.Voice>())
                .filter { it.locale.language == want }
                .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.name })
            val saved = prefs().getString("voice_$lg", null)
            vs.firstOrNull { it.name == saved } ?: vs.firstOrNull()
        } catch (_: Exception) { null }
    }

    private fun applyVoice() {
        val lg = prefs().getString("lang", "hi") ?: "hi"
        val want = if (lg == "hi") Locale("hi", "IN") else Locale("en", "IN")
        val r = tts.setLanguage(want)
        val missing = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED
        prefs().edit().putBoolean("hiMissing", lg == "hi" && missing).apply()
        if (missing) {
            if (tts.setLanguage(Locale("en", "IN")) < TextToSpeech.LANG_AVAILABLE) tts.setLanguage(Locale.US)
        } else {
            try { voiceFor(lg)?.let { tts.voice = it } } catch (_: Exception) {}
        }
        tts.setSpeechRate(prefs().getFloat("rate", 1.0f))
        tts.setPitch(1.0f)
    }

    override fun onInit(s: Int) {
        if (s == TextToSpeech.SUCCESS) {
            applyVoice()
            ttsReady = true
            if (pendingTalk || keepListening()) { pendingTalk = false; listen() }
        }
    }

    private fun resume(fast: Boolean = false) {
        convoUntil = System.currentTimeMillis() + 20000
        if (keepListening()) {
            st(1)
            h.postDelayed({ listen() }, if (fast) 100L else 350L)
        } else {
            setMute(false)
            st(0)
        }
    }

    private fun say(t: String, after: () -> Unit = { resume() }) {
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

    private val recListener = object : RecognitionListener {
        override fun onResults(r: Bundle?) {
            errCount = 0
            val list = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
            val t = list.firstOrNull { wakeRx.containsMatchIn(it) } ?: list.firstOrNull() ?: ""
            handle(t)
        }

        override fun onError(e: Int) {
            if (e != 6 && e != 7) {
                errCount++
                if (errCount <= 2) note("\u26A0 Mic dikkat ($e), dobara koshish kar raha hoon")
                if (e == 11 || e == 5 || e == 8 || e == 12 || e == 13) killRec()
                if (errCount >= 6) {
                    paused = true; commandMode = false
                    setMute(false); st(0)
                    note("\u26A0 Mic busy hai. Screen recorder ya dusra assistant band karo, phir Voice mode ya START dobara dabao.")
                    return
                }
            }
            if (e == 12 || e == 13) recLang = "en-IN"
            if (keepListening()) {
                var d = if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1500L else 300L
                if (e == 11 || e == 5 || e == 12 || e == 13) d = minOf(4000L, 900L * maxOf(1, errCount))
                h.postDelayed({ if (!busy) { commandMode = commandMode && e == 7; listen() } }, d)
            } else {
                commandMode = false
                setMute(false); st(0)
                if (e == 6 || e == 7) note("Kuch suna nahi, dobara boliye.")
            }
        }

        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() { errCount = 0; if (voiceMode || commandMode) blip() }
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(p: Bundle?) {}
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    private fun listen() {
        if (busy || paused) return
        h.post {
            st(1)
            setMute(true)
            if (sr != null) { try { sr?.cancel() } catch (_: Exception) { killRec() } }
            if (sr == null) {
                sr = SpeechRecognizer.createSpeechRecognizer(this)
                sr?.setRecognitionListener(recListener)
            }
            val code = recLang ?: (if (prefs().getString("lang", "hi") == "en") "en-IN" else "hi-IN")
            val preferOffline = NetworkUtils.brainMode(this) == NetworkUtils.MODE_OFFLINE || !NetworkUtils.isOnline(this)
            try {
                sr?.startListening(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, code)
                        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
                        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
                        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
                        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                )
            } catch (_: Exception) {
                killRec()
                h.postDelayed({ listen() }, 800)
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
        if (commandMode) { commandMode = false; ask(text); return }
        if (voiceMode || always || System.currentTimeMillis() < convoUntil) {
            val w = wakeRx.find(text)
            val q = if (w != null && w.range.first <= 2) text.substring(w.range.last + 1).trim(' ', ',', '.', '!') else text.trim()
            if (q.length > 1) ask(q)
            else if (w != null) say(if (effLang() == "hi") "जी, बोलिए" else "Ji, boliye")
            else if (keepListening()) listen()
            return
        }
        val m = wakeRx.find(text)
        if (m == null) { if (keepListening()) listen(); return }
        wakeScreen()
        val rest = text.substring(m.range.last + 1).trim(' ', ',', '.', '!')
        if (rest.length > 1) ask(rest) else {
            commandMode = true
            say(if (effLang() == "hi") "जी, बोलिए" else "Ji, boliye")
        }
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
        Thread {
            val out = try {
                Brain.respond(this, hist, q, lg) { toast(it) }
            } catch (e: Exception) {
                toast("Error: ${e.message}")
                JSONObject().put("say", "Kuch gadbad ho gayi.")
            }
            h.post {
                val results = ArrayList<String>()
                val acts = out.optJSONArray("actions")
                if (acts != null && acts.length() > 0) wakeScreen()
                if (acts != null) for (i in 0 until acts.length()) results.add(Actions.run(this, acts.getJSONObject(i), lg))
                val okSay = if (lg == "hi") "ठीक है" else "Ho gaya"
                val (sayText, det) = Actions.sayAndDetail(results, out.optString("say", okSay), out.optString("detail"))
                if (det.isNotBlank()) note(det)
                if (!out.optBoolean("local")) {
                    val keep = JSONObject(out.toString()); keep.remove("detail")
                    hist.put(JSONObject().put("role", "user").put("content", q))
                    hist.put(JSONObject().put("role", "assistant").put("content", keep.toString()))
                }
                busy = false
                val quiet = results.isNotEmpty() && results.all { it == "ok" }
                if (quiet) {
                    beep()
                    resume(true)
                } else {
                    note("Sarvesh: $sayText")
                    say(Brain.spoken(sayText))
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
        try { unregisterReceiver(callRx) } catch (_: Exception) {}
        setMute(false); st(0); killRec(); tts.shutdown(); super.onDestroy()
    }
}
