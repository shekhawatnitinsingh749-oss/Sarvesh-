package com.nitin.jarvis

import android.Manifest
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.view.KeyEvent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MsgDraft(val target: String, val channel: String, val at: Long)

// Confirmation gate for sensitive actions (SMS, WhatsApp, ambiguous calls, scheduled messages) + multi-turn draft slot
object Pending {
    @Volatile var action: JSONObject? = null
    @Volatile var at: Long = 0L
    @Volatile var draft: MsgDraft? = null
}

data class Cand(val name: String, val num: String, val score: Int, val ambiguous: Boolean)

// Hindi/Roman fuzzy matching with cached launcher app lookup for instant speed
object Match {
    private val dev = mapOf(
        'क' to "k", 'ख' to "k", 'ग' to "g", 'घ' to "g", 'ङ' to "n", 'च' to "c", 'छ' to "c", 'ज' to "j", 'झ' to "j", 'ञ' to "n",
        'ट' to "t", 'ठ' to "t", 'ड' to "d", 'ढ' to "d", 'ण' to "n", 'त' to "t", 'थ' to "t", 'द' to "d", 'ध' to "d", 'न' to "n",
        'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "b", 'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "s", 'ष' to "s", 'स' to "s", 'ह' to "", 'ं' to "n", 'ँ' to "n"
    )
    @Volatile private var appCache: List<Pair<String, String>> = emptyList()
    @Volatile private var appCacheAt: Long = 0L

    fun skel(s: String): String {
        var t = s.lowercase(Locale.ROOT)
        t = t.replace("ch", "C").replace("ph", "f").replace("kh", "k").replace("gh", "g").replace("bh", "b")
            .replace("dh", "d").replace("th", "t").replace("jh", "j").replace("sh", "s")
        val sb = StringBuilder()
        for (ch in t) {
            val m: String? = when {
                dev.containsKey(ch) -> dev[ch]
                ch == 'C' -> "c"
                ch == 'c' || ch == 'q' -> "k"
                ch == 'w' -> "v"
                ch == 'x' -> "ks"
                ch == 'z' -> "j"
                ch in "aeiouh" -> ""
                ch in 'a'..'z' || ch in '0'..'9' -> ch.toString()
                else -> ""
            }
            if (!m.isNullOrEmpty()) for (x in m) if (sb.isEmpty() || sb[sb.length - 1] != x) sb.append(x)
        }
        return sb.toString()
    }

    fun dist(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + (if (a[i - 1] == b[j - 1]) 0 else 1))
                prev = tmp
            }
        }
        return dp[b.length]
    }

    fun score(q: String, cand: String): Int? {
        val ql = q.lowercase(Locale.ROOT).trim()
        val cl = cand.lowercase(Locale.ROOT).trim()
        if (ql.isEmpty() || cl.isEmpty()) return null
        if (cl == ql) return 0
        if (cl.contains(ql) || (cl.length >= 3 && ql.contains(cl))) return 1
        val qs = skel(ql)
        val cs = skel(cl)
        if (qs.isEmpty() || cs.isEmpty()) return null
        val d = dist(qs, cs)
        val lim = if (qs.length <= 2) 0 else if (qs.length <= 5) 1 else 2
        return if (d <= lim) 2 + d else null
    }

    fun warmApps(c: Context) {
        try {
            val pm = c.packageManager
            val l = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            appCache = l.map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            appCacheAt = System.currentTimeMillis()
        } catch (_: Exception) {}
    }

    fun app(c: Context, name: String): Pair<String, String>? {
        val now = System.currentTimeMillis()
        if (appCache.isEmpty() || now - appCacheAt > 300_000L) warmApps(c)
        var best: Pair<String, String>? = null
        var bs = 99
        for (pair in appCache) {
            val s = score(name, pair.first) ?: continue
            if (s < bs) {
                bs = s
                best = pair
                if (s == 0) break
            }
        }
        return best
    }

    fun best(c: Context, name: String): Cand? {
        val cleaned = name.trim()
        val list = ArrayList<Triple<String, String, Int>>()
        try {
            c.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use { cur ->
                while (cur.moveToNext()) {
                    val n = cur.getString(0) ?: continue
                    val num = cur.getString(1) ?: continue
                    var s: Int? = score(cleaned, n)
                    for (tok in n.split(' ')) {
                        val t = score(cleaned, tok)
                        if (t != null && (s == null || t < s)) s = t
                    }
                    if (s != null) list.add(Triple(n, num, s))
                }
            }
        } catch (_: Exception) {}
        if (list.isEmpty()) return null
        val min = list.minOf { it.third }
        val top = list.filter { it.third == min }
        val distinct = top.map { x -> x.second.filter { it.isDigit() }.takeLast(10) }.toSet().size
        return Cand(top[0].first, top[0].second, min, distinct > 1)
    }

    fun contact(c: Context, name: String): String? = best(c, name)?.num

    fun ascii(t: String): String =
        t.map { if (it.isDigit()) Character.forDigit(Character.digit(it, 10), 10) else it }.joinToString("")

    fun number(c: Context, t: String): String? {
        val d = ascii(t).filter { it.isDigit() || it == '+' }
        return if (d.count { it.isDigit() } >= 5) d else contact(c, t)
    }
}

object Actions {
    private const val DETAIL_SEP = "\u001F"
    private class Res(val num: String?, val label: String, val sure: Boolean)

    private fun launch(c: Context, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val a = JarvisAccessibility.inst
        if (a != null) a.startActivity(i) else c.startActivity(i)
    }

    fun sayAndDetail(results: List<String>, defaultSay: String, defaultDetail: String = ""): Pair<String, String> {
        results.firstOrNull { it.startsWith("!") }?.let { return it.substring(1) to defaultDetail }
        results.firstOrNull { it.startsWith("?") }?.let { return it.substring(1) to defaultDetail }
        results.firstOrNull { it.startsWith("=") }?.let {
            val raw = it.substring(1)
            val idx = raw.indexOf(DETAIL_SEP)
            return if (idx >= 0) {
                raw.substring(0, idx) to raw.substring(idx + 1).ifBlank { defaultDetail }
            } else {
                raw to defaultDetail
            }
        }
        return defaultSay to defaultDetail
    }

    fun sayFor(results: List<String>, default: String): String = sayAndDetail(results, default).first

    private fun resolve(c: Context, target: String): Res {
        val d = Match.ascii(target).filter { it.isDigit() || it == '+' }
        if (d.count { it.isDigit() } >= 5) return Res(d, d, true)
        val b = Match.best(c, target) ?: return Res(null, target, false)
        return Res(b.num, b.name, b.score == 0 && !b.ambiguous)
    }

    private fun ask(a: JSONObject, num: String?, q: String): String {
        val p = JSONObject(a.toString())
        if (num != null) p.put("number", num)
        Pending.action = p
        Pending.at = System.currentTimeMillis()
        return "?" + q
    }

    // Smart fast polling for WhatsApp Send button across all windows (past Gboard/IME) with gesture tap fallback
    private fun pollWhatsAppSend(onDone: (Boolean) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        var tries = 0
        val maxTries = 28 // ~6.5 seconds max, stops immediately once clicked!
        val task = object : Runnable {
            override fun run() {
                tries++
                val acc = JarvisAccessibility.inst
                if (acc != null && acc.clickWhatsAppSend()) {
                    onDone(true)
                    return
                }
                if (tries < maxTries) {
                    handler.postDelayed(this, 220L)
                } else {
                    onDone(false)
                }
            }
        }
        handler.postDelayed(task, 300L)
    }

    private fun accFixMsg(c: Context, hi: Boolean, offEn: String, offHi: String): String {
        return if (JarvisAccessibility.isEnabledInSettings(c)) {
            if (hi) "Accessibility Settings में ON है पर service disconnected है — Settings में OFF करके दोबारा ON कीजिए!"
            else "Accessibility Settings mein ON hai par service disconnected hai — toggle OFF karke dubara ON karo!"
        } else {
            if (hi) offHi else offEn
        }
    }

    @Suppress("DEPRECATION")
    fun run(c: Context, a: JSONObject, lang: String = "hinglish"): String {
        val hi = lang == "hi"
        fun m(en: String, h: String) = if (hi) h else en
        val acc = JarvisAccessibility.inst
        fun off() = "!" + accFixMsg(c, hi, "Accessibility ON karo", "एक्सेसिबिलिटी चालू कीजिए")
        val prefs = c.getSharedPreferences("j", Context.MODE_PRIVATE)
        val sure = a.optBoolean("confirmed") || (prefs.getBoolean("direct_send", false) && a.optBoolean("exact_match"))

        return try {
            when (a.optString("type")) {
                "open_app" -> {
                    val n = a.optString("name")
                    val r = Match.app(c, n)
                    val li = if (r == null) null else c.packageManager.getLaunchIntentForPackage(r.second)
                    if (li == null) "!" + m("$n app nahi mila", "$n ऐप नहीं मिला") else { ContextTracker.recordApp(r!!.first); launch(c, li); "ok" }
                }
                "call" -> {
                    var num = a.optString("number")
                    if (num.isBlank()) {
                        val tgt = a.optString("target")
                        val r = resolve(c, tgt)
                        if (r.num == null) return "!" + m("$tgt ka number nahi mila", "$tgt का नंबर नहीं मिला")
                        if (!r.sure && !sure) return ask(a, r.num, m("${r.label} ko call lagaun?", "${r.label} को कॉल लगाऊँ?"))
                        ContextTracker.recordContact(r.label, r.num)
                        num = r.num
                    }
                    call(c, num, a.optBoolean("speaker", true), hi)
                }
                "answer_call" -> {
                    (c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall()
                    (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isSpeakerphoneOn = true
                    "ok"
                }
                "end_call" -> {
                    (c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall()
                    "ok"
                }
                "torch" -> torch(c, a.optBoolean("on", true))
                "volume" -> volume(c, a.optInt("level", 50))
                "alarm" -> {
                    launch(
                        c,
                        Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, a.getInt("hour"))
                            .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute", 0))
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    )
                    "ok"
                }
                "timer" -> {
                    launch(
                        c,
                        Intent(AlarmClock.ACTION_SET_TIMER)
                            .putExtra(AlarmClock.EXTRA_LENGTH, a.getInt("seconds"))
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    )
                    "ok"
                }
                "youtube_search" -> {
                    val q = a.optString("query")
                    if (!NetworkUtils.isOnline(c)) {
                        return "!" + m("Internet band hai, YouTube search ke liye data/Wi-Fi chalu karo", "इंटरनेट बंद है, YouTube सर्च के लिए डेटा/वाई-फाई चालू कीजिए")
                    }
                    val u = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))
                    try { launch(c, Intent(Intent.ACTION_VIEW, u).setPackage("com.google.android.youtube")) }
                    catch (_: Exception) { launch(c, Intent(Intent.ACTION_VIEW, u)) }
                    "ok"
                }
                "web_search" -> {
                    val q = a.optString("query")
                    if (!NetworkUtils.isOnline(c)) {
                        return "!" + m("Internet band hai, web search ke liye data/Wi-Fi chalu karo", "इंटरनेट बंद है, वेब सर्च के लिए डेटा/वाई-फाई चालू कीजिए")
                    }
                    try { launch(c, Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)) }
                    catch (_: Exception) { launch(c, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))) }
                    "ok"
                }
                "navigate" -> {
                    val p = a.optString("place")
                    try { launch(c, Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(p))).setPackage("com.google.android.apps.maps")) }
                    catch (_: Exception) { launch(c, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(p)))) }
                    "ok"
                }
                "sms" -> {
                    val txt = a.optString("text")
                    var num = a.optString("number")
                    var label = num
                    if (num.isBlank()) {
                        val tgt = a.optString("target")
                        val r = resolve(c, tgt)
                        if (r.num == null) return "!" + m("$tgt ka number nahi mila", "$tgt का नंबर नहीं मिला")
                        num = r.num
                        label = r.label
                        if (!a.optBoolean("confirmed") && !(prefs.getBoolean("direct_send", false) && r.sure)) {
                            return ask(JSONObject(a.toString()).put("exact_match", r.sure), num, m("${r.label} ko SMS bhejun: \"$txt\"?", "${r.label} को SMS भेजूँ: \"$txt\"?"))
                        }
                    } else if (!sure) {
                        return ask(a, num, m("$num par SMS bhejun: \"$txt\"?", "$num पर SMS भेजूँ: \"$txt\"?"))
                    }
                    if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                        return "!" + m("SMS permission nahi hai. Settings > Permissions allow karo.", "SMS अनुमति नहीं है। Settings > Permissions चालू कीजिए।")
                    }
                    val sm = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
                    sm.sendMultipartTextMessage(num, null, sm.divideMessage(txt), null, null)
                    ContextTracker.recordMessage(a.optString("target").ifBlank { label }, txt, "sms", num)
                    "=" + m("$label ko SMS bhej diya", "$label को SMS भेज दिया")
                }
                "whatsapp" -> {
                    val txt = a.optString("text")
                    var num0 = a.optString("number")
                    var label = num0
                    if (num0.isBlank()) {
                        val tgt = a.optString("target", a.optString("number"))
                        val r = resolve(c, tgt)
                        if (r.num == null) return "!" + m("$tgt ka number nahi mila", "$tgt का नंबर नहीं मिला")
                        num0 = r.num
                        label = r.label
                        if (!a.optBoolean("confirmed") && !(prefs.getBoolean("direct_send", false) && r.sure)) {
                            return ask(JSONObject(a.toString()).put("exact_match", r.sure), num0, m("${r.label} ko WhatsApp bhejun: \"$txt\"?", "${r.label} को WhatsApp भेजूँ: \"$txt\"?"))
                        }
                    } else if (!sure) {
                        return ask(a, num0, m("$num0 par WhatsApp bhejun: \"$txt\"?", "$num0 पर WhatsApp भेजूँ: \"$txt\"?"))
                    }

                    var num = num0.filter { it.isDigit() }
                    if (num.startsWith("00")) num = num.substring(2)
                    if (num.length == 11 && num.startsWith("0")) num = num.substring(1)
                    if (num.length == 10) num = "91$num"
                    ContextTracker.recordMessage(a.optString("target").ifBlank { label }, txt, "whatsapp", num0)

                    // Direct whatsapp:// deep link opens chat FAST (no slow wa.me web redirect!)
                    val deepUri = Uri.parse("whatsapp://send?phone=$num&text=" + Uri.encode(txt))
                    val webUri = Uri.parse("https://wa.me/$num?text=" + Uri.encode(txt))
                    var opened = false
                    for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
                        try {
                            launch(c, Intent(Intent.ACTION_VIEW, deepUri).setPackage(pkg))
                            opened = true
                            break
                        } catch (_: Exception) {}
                    }
                    if (!opened) {
                        launch(c, Intent(Intent.ACTION_VIEW, webUri))
                    }

                    val autoSend = prefs.getBoolean("wa_autosend", true)
                    if (txt.isNotBlank() && autoSend) {
                        if (JarvisAccessibility.inst != null) {
                            pollWhatsAppSend { clicked ->
                                if (clicked) {
                                    JarvisService.log?.invoke("WhatsApp message send ho gaya! (${JarvisAccessibility.lastActionDiag})")
                                } else {
                                    JarvisService.log?.invoke("\u26A0 WhatsApp Send button auto-click nahi hua (${JarvisAccessibility.lastActionDiag}) — bas ek baar Send daba dein.")
                                }
                            }
                            "=" + m("$label ko WhatsApp bhej raha hoon…", "$label को WhatsApp भेज रहा हूँ…")
                        } else {
                            "=" + accFixMsg(
                                c, hi,
                                "WhatsApp khul gaya hai (draft). Auto-send ke liye Settings mein Accessibility ON karo!",
                                "WhatsApp खुल गया है (ड्राफ्ट)। ऑटो-सेंड के लिए Settings में एक्सेसिबिलिटी ON कीजिए!"
                            )
                        }
                    } else {
                        "=" + m("$label ki WhatsApp chat khol di", "$label की WhatsApp चैट खोल दी")
                    }
                }
                "remind" -> {
                    val txt = a.optString("text")
                    val title = a.optString("title").ifBlank { m("Yaad dilana", "याद दिलाना") }
                    if (txt.isNotBlank()) {
                        (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("sarvesh", txt))
                    }
                    val app = a.optString("app")
                    val noteBody = if (app.isNotBlank() && txt.isNotBlank()) {
                        m("Caption copy ho gaya, $app mein paste kar do", "कैप्शन कॉपी हो गया, $app में पेस्ट कर दीजिए")
                    } else {
                        txt
                    }
                    Tasks.notify(c, title, noteBody)
                    if (app.isNotBlank()) {
                        val r = Match.app(c, app)
                        val li = if (r == null) null else c.packageManager.getLaunchIntentForPackage(r.second)
                        if (li != null) launch(c, li)
                    }
                    "ok"
                }
                "schedule" -> {
                    val task = a.optJSONObject("task") ?: return "!" + m("Kya karna hai samajh nahi aaya", "क्या करना है समझ नहीं आया")
                    var ms: Long? = null
                    try { ms = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(a.optString("when"))?.time } catch (_: Exception) {}
                    if (ms == null) return "!" + m("Samay samajh nahi aaya", "समय समझ नहीं आया")
                    val at: Long = ms
                    if (at < System.currentTimeMillis() + 15000) return "!" + m("Ye samay nikal chuka hai", "यह समय निकल चुका है")
                    val whenTxt = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date(at))
                    val ty = task.optString("type")
                    if ((ty == "sms" || ty == "whatsapp") && task.optString("number").isBlank()) {
                        val tgt = task.optString("target")
                        val r = resolve(c, tgt)
                        if (r.num == null) return "!" + m("$tgt ka number nahi mila", "$tgt का नंबर नहीं मिला")
                        task.put("number", r.num)
                        if (!sure) return ask(a, null, m("${r.label} ko $whenTxt par bhej dun?", "${r.label} को $whenTxt पर भेज दूँ?"))
                    }
                    Tasks.add(c, at, task)
                    val rep = task.optString("repeat")
                    val repLabel = when (rep) {
                        "daily" -> m(" (roz)", " (रोज़)")
                        "weekly" -> m(" (har hafte)", " (हर हफ्ते)")
                        else -> ""
                    }
                    "=" + m("Theek hai, $whenTxt$repLabel par ho jayega", "ठीक है, $whenTxt$repLabel पर हो जाएगा")
                }
                "list_tasks" -> {
                    val (say, det) = Tasks.formatList(c, lang)
                    "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                }
                "delete_task" -> {
                    val idx = a.optInt("index", -1)
                    if (Tasks.deleteAt(c, idx)) "=" + m("Task $idx hata diya", "टास्क $idx हटा दिया")
                    else "!" + m("Task $idx nahi mila", "टास्क $idx नहीं मिला")
                }
                "clear_tasks" -> {
                    Tasks.clear(c)
                    "=" + m("Saare scheduled tasks hata diye", "सारे शेड्यूल्ड टास्क हटा दिए")
                }
                "note_add" -> {
                    val txt = a.optString("text")
                    val n = MemoryStore.addNote(c, txt)
                    "=" + m("Yaad rakh liya (Note #$n): $txt", "याद रख लिया (नोट #$n): $txt")
                }
                "note_list" -> {
                    val (say, det) = MemoryStore.formatNotes(c, lang)
                    "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                }
                "note_delete" -> {
                    val idx = a.optInt("index", -1)
                    if (MemoryStore.deleteNote(c, idx)) "=" + m("Note $idx hata diya", "नोट $idx हटा दिया")
                    else "!" + m("Note $idx nahi mila", "नोट $idx नहीं मिला")
                }
                "note_clear" -> {
                    MemoryStore.clearNotes(c)
                    "=" + m("Saare notes hata diye", "सारे नोट हटा दिए")
                }
                "set_name" -> {
                    val nm = a.optString("name").trim()
                    MemoryStore.setUserName(c, nm)
                    "=" + m("Theek hai $nm, ab yaad rakhunga", "ठीक है $nm, अब याद रखूँगा")
                }
                "get_name" -> {
                    val nm = MemoryStore.getUserName(c)
                    if (nm.isBlank()) "=" + m("Abhi naam save nahi hai. Kaho: mera naam ... hai", "अभी नाम सेव नहीं है। कहें: मेरा नाम ... है")
                    else "=" + m("Aapka naam $nm hai", "आपका नाम $nm है")
                }
                "device_info" -> {
                    val (say, det) = ModelDownloadManager.formatDeviceSummary(c, lang)
                    "=" + "$say$DETAIL_SEP$det"
                }
                "media" -> {
                    val code = when (a.optString("cmd")) {
                        "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                        "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                        "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                        "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
                        else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    }
                    val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                    "ok"
                }
                "settings" -> {
                    val act = when (a.optString("page")) {
                        "wifi" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        "hotspot" -> "android.settings.TETHER_SETTINGS"
                        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                        "sound" -> Settings.ACTION_SOUND_SETTINGS
                        "display" -> Settings.ACTION_DISPLAY_SETTINGS
                        "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                        else -> Settings.ACTION_SETTINGS
                    }
                    launch(c, Intent(act))
                    "ok"
                }
                "battery" -> {
                    val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                    val lv = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    val batIntent = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                    val extra = if (charging) m(" (charging)", " (चार्ज हो रही है)") else ""
                    "=" + m("Battery $lv percent hai$extra", "बैटरी $lv प्रतिशत है$extra")
                }
                "time" -> {
                    val t = SimpleDateFormat("h:mm a", Locale.ENGLISH).format(Date())
                    "=" + m("Abhi $t hue hain", "अभी $t हुए हैं")
                }
                "date" -> {
                    val d = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH).format(Date())
                    "=" + m("Aaj $d hai", "आज $d है")
                }
                "battery_alert" -> {
                    val en = a.optBoolean("enabled", true)
                    val pct = a.optInt("percent", prefs.getInt("charge_alert_pct", 80)).coerceIn(50, 100)
                    prefs.edit().putBoolean("charge_alert_on", en).putInt("charge_alert_pct", pct).apply()
                    if (en) {
                        "=" + m("Theek hai, $pct percent charge hone par bata dunga!", "ठीक है, $pct प्रतिशत चार्ज होने पर बता दूँगा!")
                    } else {
                        "=" + m("Battery charge alert band kar diya.", "बैटरी चार्ज अलर्ट बंद कर दिया।")
                    }
                }
                "away_mode" -> {
                    val en = a.optBoolean("enabled", true)
                    prefs.edit().putBoolean("away_mode", en).putBoolean("auto_dm_on", en).apply()
                    if (en) {
                        val nlOn = SarveshNotificationListener.isEnabledInSettings(c)
                        val note = if (nlOn) {
                            m(
                                "Away Mode ON hai! Ab unanswered call par SMS/speaker reply aur WhatsApp, Instagram DM, SMS, Telegram par Auto-DM jayega.",
                                "अवे मोड ON है! अब कॉल पर SMS/स्पीकर रिप्लाई और WhatsApp, Instagram DM, SMS, Telegram पर ऑटो-DM जाएगा।"
                            )
                        } else {
                            m(
                                "Away Mode ON hai (call SMS ready). WhatsApp/Instagram Auto-DM ke liye Settings > Notification Access ON karo!",
                                "अवे मोड ON है (कॉल SMS तैयार)। WhatsApp/Instagram ऑटो-DM के लिए Settings > Notification Access ON कीजिए!"
                            )
                        }
                        "=" + note
                    } else {
                        val cnt = SarveshNotificationListener.logCount(c)
                        "=" + m(
                            "Welcome back! Away Mode & Auto-DM band kar diya. Kul $cnt auto-reply bheje gaye.",
                            "स्वागत है! अवे मोड और ऑटो-DM बंद कर दिया। कुल $cnt ऑटो-रिप्लाई भेजे गए।"
                        )
                    }
                }
                "away_log" -> {
                    val (say, det) = SarveshNotificationListener.formatLog(c, lang)
                    "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                }
                "job_resume" -> {
                    val prof = JobHelper.getProfile(c)
                    val res = JobHelper.resumeTemplate(prof)
                    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("sarvesh_resume", res))
                    "=" + m("Resume template ready aur copy ho gaya!", "रिज्यूमे टेम्पलेट तैयार और कॉपी हो गया!") + DETAIL_SEP + res
                }
                "job_cover" -> {
                    val prof = JobHelper.getProfile(c)
                    val res = JobHelper.coverLetter(prof)
                    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("sarvesh_cover", res))
                    "=" + m("Cover letter ready aur copy ho gaya!", "कवर लेटर तैयार और कॉपी हो गया!") + DETAIL_SEP + res
                }
                "job_hr_msg" -> {
                    val prof = JobHelper.getProfile(c)
                    val res = JobHelper.hrColdMessage(prof)
                    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("sarvesh_hr", res))
                    "=" + m("HR message ready aur copy ho gaya! WhatsApp/LinkedIn/Email par paste karke bhejo.", "HR मैसेज तैयार और कॉपी हो गया!") + DETAIL_SEP + res
                }
                "job_interview" -> {
                    val prof = JobHelper.getProfile(c)
                    val res = JobHelper.interviewPrep(prof.optString("role", "Developer"))
                    "=" + m("Interview prep guide screen par hai!", "इंटरव्यू तैयारी गाइड स्क्रीन पर है!") + DETAIL_SEP + res
                }
                "job_search" -> {
                    if (!NetworkUtils.isOnline(c)) {
                        return "!" + m("Job portal kholne ke liye internet chalu karo. Offline resume/cover letter ready hai!", "जॉब पोर्टल के लिए इंटरनेट चालू कीजिए। ऑफलाइन रिज्यूमे/कवर लेटर तैयार है!")
                    }
                    val q = a.optString("query", "developer")
                    val portal = a.optString("portal", "naukri")
                    val url = when (portal) {
                        "linkedin" -> "https://www.linkedin.com/jobs/search/?keywords=" + Uri.encode(q)
                        "indeed" -> "https://in.indeed.com/jobs?q=" + Uri.encode(q)
                        "internshala" -> "https://internshala.com/internships/keywords-" + Uri.encode(q)
                        else -> "https://www.naukri.com/" + Uri.encode(q.replace(" ", "-")) + "-jobs"
                    }
                    launch(c, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    "=" + m("$portal par '$q' jobs khol raha hoon.", "$portal पर '$q' जॉब्स खोल रहा हूँ।")
                }
                "watch_stop" -> {
                    AppWatch.stop()
                    "=" + m("App monitoring band kar di.", "ऐप मॉनिटरिंग बंद कर दी।")
                }
                "watch_status" -> {
                    "=" + AppWatch.summary()
                }
                "play_music" -> {
                    val app = a.optString("app", "spotify")
                    val query = a.optString("query").trim()
                    fun tryPlayFromSearch(pkg: String): Boolean {
                        if (query.isBlank()) return false
                        return try {
                            val pi = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                                setPackage(pkg)
                                putExtra(SearchManager.QUERY, query)
                                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                            }
                            launch(c, pi)
                            true
                        } catch (_: Exception) {
                            false
                        }
                    }
                    when (app) {
                        "ytmusic" -> {
                            val pkg = "com.google.android.apps.youtube.music"
                            if (c.packageManager.getLaunchIntentForPackage(pkg) != null) {
                                if (!tryPlayFromSearch(pkg)) {
                                    c.packageManager.getLaunchIntentForPackage(pkg)?.let { launch(c, it) }
                                }
                                "=" + m("YT Music par '$query' chala raha hoon!", "YT Music पर '$query' चला रहा हूँ!")
                            } else {
                                val u = Uri.parse("https://music.youtube.com/search?q=" + Uri.encode(query))
                                launch(c, Intent(Intent.ACTION_VIEW, u))
                                "=" + m("YT Music app nahi mila, browser mein '$query' khol diya!", "YT Music ऐप नहीं मिला, ब्राउज़र में खोल दिया!")
                            }
                        }
                        "saavn" -> {
                            val pkg = "com.jio.media.jiobeats"
                            if (c.packageManager.getLaunchIntentForPackage(pkg) != null) {
                                if (!tryPlayFromSearch(pkg)) {
                                    c.packageManager.getLaunchIntentForPackage(pkg)?.let { launch(c, it) }
                                }
                                "=" + m("JioSaavn par '$query' chala raha hoon!", "JioSaavn पर '$query' चला रहा हूँ!")
                            } else {
                                val u = Uri.parse("https://www.jiosaavn.com/search/" + Uri.encode(query))
                                launch(c, Intent(Intent.ACTION_VIEW, u))
                                "=" + m("JioSaavn app nahi mila, browser mein '$query' khol diya!", "JioSaavn ऐप नहीं मिला, ब्राउज़र में खोल दिया!")
                            }
                        }
                        else -> {
                            val spotifyPkg = "com.spotify.music"
                            if (c.packageManager.getLaunchIntentForPackage(spotifyPkg) != null) {
                                var started = tryPlayFromSearch(spotifyPkg)
                                if (!started && query.isNotBlank()) {
                                    started = try {
                                        launch(c, Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(query))).setPackage(spotifyPkg))
                                        true
                                    } catch (_: Exception) {
                                        false
                                    }
                                }
                                if (!started) {
                                    c.packageManager.getLaunchIntentForPackage(spotifyPkg)?.let { launch(c, it) }
                                }
                                if (query.isNotBlank() && JarvisAccessibility.inst != null) {
                                    val h = Handler(Looper.getMainLooper())
                                    var tries = 0
                                    val r = object : Runnable {
                                        override fun run() {
                                            tries++
                                            if (JarvisAccessibility.inst?.clickSpotifyPlay(query) == true) {
                                                JarvisService.log?.invoke("Spotify par '$query' play kar diya! (${JarvisAccessibility.lastActionDiag})")
                                                return
                                            }
                                            if (tries < 16) h.postDelayed(this, 350L)
                                        }
                                    }
                                    h.postDelayed(r, 900L)
                                }
                                ContextTracker.recordApp("Spotify")
                                val onlineNote = if (!NetworkUtils.isOnline(c)) m(" (offline mode)", " (ऑफलाइन मोड)") else ""
                                val accNote = if (JarvisAccessibility.inst == null) {
                                    " " + accFixMsg(c, hi, "Auto-play tap ke liye Accessibility ON karo.", "ऑटो-प्ले टैप के लिए एक्सेसिबिलिटी ON कीजिए।")
                                } else ""
                                "=" + m("Spotify khol kar '$query' play kar raha hoon$onlineNote.$accNote", "Spotify खोलकर '$query' चला रहा हूँ$onlineNote.$accNote")
                            } else {
                                val ytMusicPkg = "com.google.android.apps.youtube.music"
                                if (c.packageManager.getLaunchIntentForPackage(ytMusicPkg) != null) {
                                    if (!tryPlayFromSearch(ytMusicPkg)) {
                                        c.packageManager.getLaunchIntentForPackage(ytMusicPkg)?.let { launch(c, it) }
                                    }
                                    "=" + m("Spotify nahi mila, YT Music par '$query' chala raha hoon!", "Spotify नहीं मिला, YT Music पर '$query' चला रहा हूँ!")
                                } else {
                                    val u = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode("$query song"))
                                    try { launch(c, Intent(Intent.ACTION_VIEW, u).setPackage("com.google.android.youtube")) }
                                    catch (_: Exception) { launch(c, Intent(Intent.ACTION_VIEW, u)) }
                                    "=" + m("Spotify installed nahi hai, YouTube par '$query' khol diya!", "Spotify इंस्टॉल नहीं है, YouTube पर '$query' खोल दिया!")
                                }
                            }
                        }
                    }
                }
                "ai_reply" -> {
                    val txt = a.optString("text").trim()
                    if (txt.isBlank()) return "!" + m("Kya jawab bhejun? Kaho: reply <jawab>", "क्या जवाब भेजूँ?")
                    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("sarvesh_reply", txt))
                    val targetPkgs = AppWatch.targetPackageSet()
                    if (acc == null) {
                        "=" + accFixMsg(
                            c, hi,
                            "Jawab clipboard par copy hai — seedha bhejne ke liye Settings mein Accessibility ON karo!",
                            "जवाब क्लिपबोर्ड पर कॉपी है — सीधे भेजने के लिए एक्सेसिबिलिटी ON कीजिए!"
                        )
                    } else if (acc.enterTextInPackage(targetPkgs, txt, autoClickSend = true)) {
                        "=" + m("Jawab bhej diya: \"$txt\" (${JarvisAccessibility.lastActionDiag})", "जवाब भेज दिया: \"$txt\"")
                    } else {
                        "=" + m("Input box nahi mila — jawab clipboard par copy hai, active chat khol kar paste kar dein.", "इनपुट बॉक्स नहीं मिला — जवाब क्लिपबोर्ड पर कॉपी है।")
                    }
                }
                "watch_current" -> {
                    if (acc == null) return "!" + accFixMsg(
                        c, hi,
                        "Active chat par dhyan rakhne ke liye Accessibility ON karo!",
                        "चैट पर ध्यान रखने के लिए एक्सेसिबिलिटी ON कीजिए!"
                    )
                    val snap = acc.snapshotForeground()
                    val rawPkg = snap?.pkg.orEmpty()
                    val watchPkg = if (rawPkg == c.packageName) "" else rawPkg
                    val label = if (watchPkg.isNotBlank()) {
                        try {
                            val ai = c.packageManager.getApplicationInfo(watchPkg, 0)
                            c.packageManager.getApplicationLabel(ai).toString()
                        } catch (_: Exception) { watchPkg.substringAfterLast('.') }
                    } else "Chat App"
                    AppWatch.start(c, label, watchPkg) { alertMsg ->
                        JarvisService.speakAlert?.invoke(alertMsg)
                        JarvisService.log?.invoke(alertMsg)
                    }
                    if (watchPkg.isBlank()) {
                        "=" + m("Ab jo bhi chat app khologe us par dhyan rakhunga! Koi sawal pooche to bolkar bata dunga — 'reply <jawab>' kehna.", "अब जो भी चैट ऐप खोलेंगे उस पर ध्यान रखूँगा!")
                    } else {
                        "=" + m("$label par dhyan rakh raha hoon! Koi sawal pooche to bolkar bata dunga — 'reply <jawab>' kehna.", "$label पर ध्यान रख रहा हूँ! सवाल पूछे तो बता दूँगा।")
                    }
                }
                "learn_rule" -> {
                    val trig = a.optString("trigger").trim()
                    val actCmd = a.optString("action").trim()
                    val count = SelfConfig.addRule(c, trig, actCmd)
                    if (count > 0) {
                        "=" + m("Seekh liya! Jab '$trig' kahoge to '$actCmd' karunga. (Total rules: $count)", "सीख लिया! जब '$trig' कहोगे तो '$actCmd' करूँगा।")
                    } else {
                        "!" + m("Rule samajh nahi aaya. Example: jab main gym kahun to volume 90 karo", "रूल समझ नहीं आया।")
                    }
                }
                "list_rules" -> {
                    val (say, det) = SelfConfig.formatRules(c)
                    "=" + "$say$DETAIL_SEP$det"
                }
                "delete_rule" -> {
                    val idx = a.optInt("index", -1)
                    if (SelfConfig.deleteRule(c, idx)) "=" + m("Rule #$idx hata diya.", "रूल #$idx हटा दिया।")
                    else "!" + m("Rule #$idx nahi mila.", "रूल #$idx नहीं मिला।")
                }
                "clear_rules" -> {
                    SelfConfig.clearRules(c)
                    "=" + m("Saare custom rules hata diye.", "सारे कस्टम रूल्स हटा दिए।")
                }
                "self_setting" -> {
                    val sk = a.optString("key")
                    val sv = a.optString("value")
                    when (sk) {
                        "lang" -> {
                            prefs.edit().putString("lang", sv).apply()
                            val lbl = when (sv) { "hi" -> "Hindi"; "en" -> "English"; else -> "Hinglish" }
                            "=" + "Theek hai, ab se $lbl mein baat karunga!"
                        }
                        "rate" -> {
                            val rv = sv.toFloatOrNull()?.coerceIn(0.6f, 1.5f) ?: 1.0f
                            prefs.edit().putFloat("rate", rv).apply()
                            "=" + "Theek hai, bolne ki speed ${rv}x set kar di!"
                        }
                        "nickname" -> {
                            MemoryStore.setUserName(c, sv)
                            "=" + "Theek hai $sv, ab se aapko $sv hi kahunga!"
                        }
                        "default_msg_channel" -> {
                            val ch = if (sv == "sms") "sms" else "whatsapp"
                            prefs.edit().putString("default_msg_channel", ch).apply()
                            "=" + "Default message app ab ${if (ch == "sms") "SMS" else "WhatsApp"} set kar diya!"
                        }
                        "direct_send" -> {
                            val on = sv == "true"
                            prefs.edit().putBoolean("direct_send", on).apply()
                            "=" + if (on) "Direct Send ON kar diya! Exact match par seedha send hoga."
                            else "Confirmation ON kar diya! Message bhejne se pehle hamesha poochunga."
                        }
                        "brain_mode" -> {
                            val bm = when (sv) {
                                NetworkUtils.MODE_OFFLINE -> NetworkUtils.MODE_OFFLINE
                                NetworkUtils.MODE_ONLINE -> NetworkUtils.MODE_ONLINE
                                else -> NetworkUtils.MODE_AUTO
                            }
                            prefs.edit().putString("brain_mode", bm).apply()
                            "=" + "Brain mode ab ${bm.uppercase(Locale.ROOT)} set ho gaya!"
                        }
                        else -> "!" + m("Ye setting samajh nahi aayi", "यह सेटिंग समझ नहीं आई")
                    }
                }
                "ai_handoff" -> {
                    val appName = a.optString("app", "Claude")
                    val prompt = a.optString("prompt").trim()
                    if (prompt.isNotBlank()) ContextTracker.recordAiPrompt(appName, prompt)
                    val knownPkgs = when (appName.lowercase(Locale.ROOT)) {
                        "claude" -> listOf("com.anthropic.claude")
                        "chatgpt" -> listOf("com.openai.chatgpt")
                        "gemini" -> listOf("com.google.android.apps.bard", "com.google.android.googlequicksearchbox")
                        else -> emptyList()
                    }
                    var matchedPkg = knownPkgs.firstOrNull { c.packageManager.getLaunchIntentForPackage(it) != null }
                    if (matchedPkg == null) {
                        matchedPkg = Match.app(c, appName)?.second
                    }
                    if (prompt.isNotBlank()) {
                        (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("sarvesh_prompt", prompt))
                    }
                    val li = if (matchedPkg != null) c.packageManager.getLaunchIntentForPackage(matchedPkg) else null
                    if (li == null) {
                        val url = when (appName.lowercase(Locale.ROOT)) {
                            "claude" -> "https://claude.ai/new"
                            "chatgpt" -> "https://chatgpt.com"
                            else -> "https://gemini.google.com"
                        }
                        launch(c, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        return "=" + m(
                            "$appName app nahi mila, browser mein khol diya hai. Prompt clipboard par copy hai!",
                            "$appName ऐप नहीं मिला, ब्राउज़र में खोल दिया है। प्रॉम्प्ट क्लिपबोर्ड पर कॉपी है!"
                        )
                    }
                    launch(c, li)
                    val targetPkg = matchedPkg ?: return "ok"
                    val watchPkgs = setOf(targetPkg)
                    val autoTypeOn = JarvisAccessibility.inst != null
                    if (prompt.isNotBlank() && autoTypeOn) {
                        val h = Handler(Looper.getMainLooper())
                        var tries = 0
                        val r = object : Runnable {
                            override fun run() {
                                tries++
                                val okType = JarvisAccessibility.inst?.enterTextInPackage(watchPkgs, prompt, autoClickSend = true) == true
                                if (okType) {
                                    JarvisService.log?.invoke("$appName mein prompt bhej diya! (${JarvisAccessibility.lastActionDiag}) Ab sawal/jawab ka dhyan rakh raha hoon.")
                                } else if (tries < 16) {
                                    h.postDelayed(this, 300L)
                                } else {
                                    JarvisService.log?.invoke("$appName khul gaya hai — prompt clipboard par ready hai, paste kar dein.")
                                }
                            }
                        }
                        h.postDelayed(r, 650L)
                    }
                    if (a.optBoolean("watch", true)) {
                        AppWatch.start(c, appName, targetPkg) { alertMsg ->
                            JarvisService.speakAlert?.invoke(alertMsg)
                            JarvisService.log?.invoke(alertMsg)
                        }
                    }
                    if (autoTypeOn) {
                        "=" + m(
                            "$appName khol kar prompt bhej raha hoon! Koi sawal pooche to bolkar bataunga — 'reply <jawab>' kehna.",
                            "$appName खोलकर प्रॉम्प्ट भेज रहा हूँ! कोई सवाल पूछे तो बता दूँगा।"
                        )
                    } else {
                        "=" + accFixMsg(
                            c, hi,
                            "$appName khol diya hai aur prompt clipboard par copy hai. Auto-send aur poora dhyan rakhne ke liye Accessibility ON karo.",
                            "$appName खोल दिया है और प्रॉम्प्ट क्लिपबोर्ड पर कॉपी है। ऑटो-सेंड और ध्यान रखने के लिए एक्सेसिबिलिटी ON कीजिए।"
                        )
                    }
                }
                "daily_brief" -> {
                    val greet = DailyBrief.buildUnlockGreeting(c, lang)
                    val (_, det) = DailyBrief.formatDigest(c, null, lang)
                    "=" + if (det.isNotBlank()) "$greet$DETAIL_SEP$det" else greet
                }
                "email_inbox" -> {
                    val (say, det) = DailyBrief.formatDigest(c, "email", lang)
                    "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                }
                "email_search" -> {
                    val q = a.optString("query").trim()
                    val (say, det) = DailyBrief.formatSearch(c, q, "email", lang)
                    val mailPkgs = listOf(
                        "com.google.android.gm",
                        "com.microsoft.office.outlook",
                        "com.yahoo.mobile.client.android.mail",
                        "com.samsung.android.email.provider",
                        "com.zoho.mail"
                    )
                    val chosenPkg = mailPkgs.firstOrNull { c.packageManager.getLaunchIntentForPackage(it) != null }
                    if (chosenPkg != null && q.isNotBlank()) {
                        c.packageManager.getLaunchIntentForPackage(chosenPkg)?.let { launch(c, it) }
                        if (acc != null) {
                            acc.searchInApp(setOf(chosenPkg), q) { ok, diag ->
                                JarvisService.log?.invoke(if (ok) "Mail search done: '$q' ($diag)" else "Mail opened — '$q' search manual karein ($diag)")
                            }
                        }
                        val openNote = if (acc != null) m(" Gmail/Mail khol kar '$q' search kar raha hoon!", " मेल खोलकर '$q' सर्च कर रहा हूँ!")
                        else m(" Mail khol diya hai — auto-search ke liye Accessibility ON karo.", " मेल खोल दिया है।")
                        "=" + "$say$openNote" + (if (det.isNotBlank()) "$DETAIL_SEP$det" else "")
                    } else {
                        "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                    }
                }
                "app_search" -> {
                    val appName = a.optString("app").trim()
                    val q = a.optString("query").trim()
                    val resolved = Match.app(c, appName)
                    val pkg = resolved?.second
                    val li = if (pkg != null) c.packageManager.getLaunchIntentForPackage(pkg) else null
                    if (li == null || pkg == null) {
                        "!" + m("$appName app phone par nahi mila.", "$appName ऐप नहीं मिला।")
                    } else {
                        ContextTracker.recordApp(resolved.first)
                        launch(c, li)
                        if (acc != null && q.isNotBlank()) {
                            acc.searchInApp(setOf(pkg), q) { ok, diag ->
                                JarvisService.log?.invoke(if (ok) "${resolved.first} mein '$q' search ho gaya ($diag)" else "${resolved.first} khul gaya — '$q' search manual karein.")
                            }
                            "=" + m("${resolved.first} khol kar '$q' search kar raha hoon!", "${resolved.first} खोलकर '$q' सर्च कर रहा हूँ!")
                        } else {
                            "=" + m("${resolved.first} khol diya hai — auto-search ke liye Accessibility ON karo.", "${resolved.first} खोल दिया है।")
                        }
                    }
                }
                "security_guard" -> {
                    launch(c, Intent(c, SecurityGuardActivity::class.java).putExtra("mode", "dashboard"))
                    val st = if (AntiTheftGuard.isGuardArmed(c)) "ARMED" else "Setup / Disarmed"
                    "=" + m("Anti-Theft Face Guard khol diya ($st)!", "एंटी-थेफ्ट फेस गार्ड खोल दिया ($st)!")
                }
                "siren_on" -> {
                    AntiTheftGuard.startSiren(c.applicationContext)
                    "=" + m("Emergency Siren chalu ho gaya! Band karne ke liye 'siren band' kaho ya Guard kholo.", "सायरन चालू हो गया!")
                }
                "siren_off" -> {
                    if (AntiTheftGuard.hasPin(c)) {
                        launch(c, Intent(c, SecurityGuardActivity::class.java).putExtra("mode", "dashboard"))
                        "=" + m("PIN set hai — Guard screen par Owner PIN daal kar siren band karein.", "PIN डालकर सायरन बंद करें।")
                    } else {
                        AntiTheftGuard.stopSiren()
                        "=" + m("Siren band kar diya.", "सायरन बंद कर दिया।")
                    }
                }
                "get_location" -> {
                    val last = AntiTheftGuard.getBestLastLocation(c)
                    val txt = AntiTheftGuard.formatLocationText(c, last)
                    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("sarvesh_location", txt))
                    if (last != null) {
                        "=" + m("Phone ki location aur Google Maps link screen par hai (copy bhi ho gaya)!", "फोन की लोकेशन स्क्रीन पर है!") + DETAIL_SEP + txt
                    } else {
                        "=" + txt
                    }
                }
                "jobs_inbox" -> {
                    val (say, det) = DailyBrief.formatDigest(c, "job", lang)
                    "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                }
                "human_look" -> {
                    launch(c, Intent(c, HumanVisionActivity::class.java).putExtra("autoSnap", true))
                    "=" + m("Mirror Eye khol raha hoon — dekhta hoon aap kya kar rahe ho!", "मिरर आई खोल रहा हूँ — देखता हूँ आप क्या कर रहे हो!")
                }
                "human_unlock" -> {
                    val on = a.optBoolean("enabled", true)
                    prefs.edit().putBoolean("human_unlock_on", on).apply()
                    "=" + if (on) m("Phone Unlock Human Greeting ON hai! Phone kholte hi emails, Apna/WorkIndia jobs aur check-in bolunga.", "फोन अनलॉक ग्रीटिंग ON है!")
                    else m("Phone Unlock Greeting band kar diya.", "फोन अनलॉक ग्रीटिंग बंद कर दिया।")
                }
                "task_box" -> {
                    launch(c, Intent(c, TaskBoxActivity::class.java))
                    "=" + m("Task Box aur Daily Streaks dashboard khol diya! (${StreakPilot.formatSummary(c)})", "टास्क बॉक्स खोल दिया!")
                }
                "sidebar_on" -> {
                    if (!Settings.canDrawOverlays(c)) {
                        launch(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}")))
                        "=" + m("Floating Sidebar ke liye 'Display over other apps' allow karo, phir dubara 'sidebar on' kaho!", "साइडबार के लिए Overlay परमिशन चालू कीजिए!")
                    } else if (FloatingSidebarService.start(c)) {
                        "=" + m("Sarvesh Floating Edge Sidebar chalu ho gaya! Ab kisi bhi app par side mein dikhega.", "फ्लोटिंग साइडबार चालू हो गया!")
                    } else {
                        "!" + m("Sidebar start nahi ho paya.", "साइडबार शुरू नहीं हो पाया।")
                    }
                }
                "sidebar_off" -> {
                    FloatingSidebarService.stop(c)
                    "=" + m("Floating Sidebar band kar diya.", "फ्लोटिंग साइडबार बंद कर दिया।")
                }
                "streak_play" -> {
                    val apps = a.optString("apps", "duolingo")
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                    StreakPilot.startQueue(c, apps) { alertMsg ->
                        JarvisService.speakAlert?.invoke(alertMsg)
                        JarvisService.log?.invoke(alertMsg)
                    }
                }
                "pilot_stop" -> {
                    StreakPilot.stop()
                    "=" + m("StreakPilot band kar diya.", "स्ट्रीक पायलट बंद कर दिया।")
                }
                "file_desk" -> {
                    launch(c, Intent(c, FileDeskActivity::class.java))
                    "=" + m("Offline File Desk & HTML Sandbox khol diya!", "ऑफलाइन फाइल डेस्क और HTML सैंडबॉक्स खोल दिया!")
                }
                "image_studio" -> {
                    launch(
                        c,
                        Intent(c, ImageStudioActivity::class.java)
                            .putExtra("prompt", a.optString("prompt"))
                            .putExtra("engine", a.optString("engine", "offline"))
                    )
                    val isNb = a.optString("engine") == "nano_banana"
                    "=" + if (isNb) m("Image Studio (Nano Banana 2 AI mode) khol diya!", "इमेज स्टूडियो (Nano Banana 2) खोल दिया!")
                    else m("Offline HD Image Studio khol diya!", "ऑफलाइन इमेज स्टूडियो खोल दिया!")
                }
                "generate_image" -> {
                    val prompt = a.optString("prompt").ifBlank { "Sarvesh Studio" }
                    val kind = a.optString("kind", "poster")
                    val engine = a.optString("engine", "offline")
                    val ratioIdx = when (kind) { "wallpaper" -> 1; "banner" -> 2; else -> 0 }

                    if (engine == "nano_banana") {
                        val res = MediaStudio.generateNanoBanana(c, prompt, ratioIdx)
                        res.fold(
                            onSuccess = { (bmp, modelUsed) ->
                                val savedFile = MediaStudio.saveToAppFiles(c, bmp, "nb2")
                                val galleryUri = MediaStudio.saveToGallery(c, bmp, prompt)
                                bmp.recycle()
                                val gNote = if (galleryUri != null) " (Gallery > Pictures/Sarvesh mein save!)" else ""
                                "=IMG:${savedFile.absolutePath}$DETAIL_SEP${m("Nano Banana 2 ($modelUsed) ne '$prompt' bana diya$gNote", "Nano Banana 2 ने '$prompt' बना दिया$gNote")}"
                            },
                            onFailure = { e ->
                                "!" + (e.message ?: "Nano Banana 2 fail — Offline HD Studio use karein.")
                            }
                        )
                    } else {
                        val styleIdx = when (kind) { "logo" -> MediaStudio.STYLE_MINIMAL; "wallpaper" -> MediaStudio.STYLE_NEON; else -> MediaStudio.STYLE_CRIMSON }
                        val bmp = MediaStudio.generateGraphic(prompt, "Created offline with Sarvesh V2.9.9", styleIdx, ratioIdx)
                        val savedFile = MediaStudio.saveToAppFiles(c, bmp, kind)
                        val galleryUri = MediaStudio.saveToGallery(c, bmp, prompt)
                        bmp.recycle()
                        val gNote = if (galleryUri != null) " (Gallery > Pictures/Sarvesh mein save!)" else ""
                        "=IMG:${savedFile.absolutePath}$DETAIL_SEP${m("'$prompt' ka $kind ban gaya$gNote", "'$prompt' का $kind बन गया$gNote")}"
                    }
                }
                "memory_dashboard" -> {
                    launch(c, Intent(c, MemoryDashboardActivity::class.java))
                    "=" + m("Memory & Chat History dashboard khol diya!", "मेमोरी और चैट हिस्ट्री डैशबोर्ड खोल दिया!")
                }
                "privacy_security" -> {
                    launch(c, Intent(c, PrivacySecurityActivity::class.java))
                    "=" + m("Privacy & Security Audit dashboard khol diya!", "प्राइवेसी और सिक्योरिटी ऑडिट डैशबोर्ड खोल दिया!")
                }
                "agent_console" -> {
                    launch(c, Intent(c, AgentConsoleActivity::class.java))
                    "=" + m("Antigravity Agent Console khol diya (20+ tools ready)!", "एंटिग्रैविटी एजेंट कंसोल खोल दिया!")
                }
                "web_research" -> {
                    val q = a.optString("query").trim()
                    val (say, det) = AgentTools.webSearchLive(c, q)
                    "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                }
                "read_url" -> {
                    val u = a.optString("url").trim()
                    val (say, det) = AgentTools.fetchUrlReadable(c, u)
                    "=" + if (det.isNotBlank()) "$say$DETAIL_SEP$det" else say
                }
                "ws_write" -> {
                    val path = a.optString("path").ifBlank { "note.txt" }
                    val content = a.optString("content")
                    val f = AgentTools.wsWrite(c, path, content)
                    "=" + m("Workspace file '${f.name}' save ho gayi (${f.length()} B)!", "फ़ाइल '${f.name}' सेव हो गई!")
                }
                "ws_read" -> {
                    val path = a.optString("path")
                    val data = AgentTools.wsRead(c, path)
                    if (data == null) "!" + m("File '$path' workspace mein nahi mili.", "फ़ाइल '$path' नहीं मिली।")
                    else "=" + m("File '$path' screen par hai!", "फ़ाइल '$path' स्क्रीन पर है!") + DETAIL_SEP + data
                }
                "ws_list" -> {
                    val files = AgentTools.wsList(c)
                    if (files.isEmpty()) "=" + m("Workspace abhi khali hai. 'file banao test.html hello' bolo!", "वर्कस्पेस अभी खाली है।")
                    else "=" + m("${files.size} workspace files mili!", "${files.size} फ़ाइलें मिलीं!") + DETAIL_SEP +
                        files.joinToString("\n") { "• ${it.name} (${it.length()} B)" }
                }
                "ws_grep" -> {
                    val q = a.optString("query")
                    val hits = AgentTools.wsGrep(c, q)
                    if (hits.isEmpty()) "=" + m("Workspace mein '$q' nahi mila.", "'$q' नहीं मिला।")
                    else "=" + m("${hits.size} matches mile!", "${hits.size} मैच मिले!") + DETAIL_SEP + hits.joinToString("\n")
                }
                "safe_cmd" -> {
                    val cmd = a.optString("cmd")
                    val out = AgentTools.runSafeCmd(c, cmd)
                    "=" + m("Command chala diya!", "कमांड चल गया!") + DETAIL_SEP + "$ $cmd\n$out"
                }
                "ws_replace" -> {
                    val p = a.optString("path").ifBlank { a.optString("file") }
                    val oldTxt = a.optString("old_text").ifBlank { a.optString("old") }
                    val newTxt = a.optString("new_text").ifBlank { a.optString("new") }
                    "=" + AgentTools.wsReplace(c, p, oldTxt, newTxt)
                }
                "preview_html" -> {
                    val f = a.optString("file").trim()
                    launch(c, Intent(c, HtmlPreviewActivity::class.java).putExtra("file", f))
                    "=" + m("Live HTML preview khol diya!", "लाइव HTML प्रीव्यू खोल दिया!")
                }
                "agent_run" -> {
                    val goal = a.optString("goal").ifBlank { "New Task" }
                    launch(c, Intent(c, AgentConsoleActivity::class.java).putExtra("auto_goal", goal))
                    "=" + m("Autonomous Agent Loop chalu kiya: '$goal'!", "ऑटोनॉमस एजेंट लूप शुरू किया: '$goal'!")
                }
                "plan_goal" -> {
                    val goal = a.optString("goal").ifBlank { "New Task" }
                    val steps = AgentTools.buildPlanSteps(goal)
                    AgentTools.savePlan(c, goal, steps)
                    launch(c, Intent(c, AgentConsoleActivity::class.java))
                    "=" + m("'$goal' ka ${steps.size}-step plan ban gaya!", "'$goal' का ${steps.size}-स्टेप प्लान बन गया!") + DETAIL_SEP +
                        steps.mapIndexed { i, s -> "${i + 1}. ${s.title}" }.joinToString("\n")
                }
                "voice_studio" -> {
                    launch(c, Intent(c, VoiceStudioActivity::class.java))
                    "=" + m("Voice & Bluetooth Mic Studio khol diya!", "वॉइस और ब्लूटूथ माइक स्टूडियो खोल दिया!")
                }
                "voice_preset" -> {
                    val pr = VoicePresets.byId(a.optString("id")) ?: VoicePresets.ALL[1]
                    VoicePresets.savePreset(c, pr)
                    "=" + m("Awaaz preset '${pr.title}' set ho gaya (pitch ${pr.pitch}, speed ${pr.rate}x)!", "आवाज़ प्रीसेट '${pr.title}' सेट हो गया!")
                }
                "voice_pitch" -> {
                    val delta = a.optDouble("delta", 0.08).toFloat()
                    val next = VoicePresets.clampPitch(VoicePresets.savedPitch(c) + delta)
                    c.getSharedPreferences("j", Context.MODE_PRIVATE).edit().putFloat("pitch", next).apply()
                    "=" + m("Awaaz pitch ${String.format(java.util.Locale.US, "%.2f", next)} kar di!", "आवाज़ पिच ${String.format(java.util.Locale.US, "%.2f", next)} कर दी!")
                }
                "bt_mic" -> {
                    val on = a.optBoolean("enabled", true)
                    c.getSharedPreferences("j", Context.MODE_PRIVATE).edit().putBoolean("bt_mic_enabled", on).apply()
                    "=" + if (on) m("Bluetooth Mic auto-route ON! Earphone band hone par phone mic khud chalega.", "ब्लूटूथ माइक ऑटो-रूट चालू!")
                    else m("Bluetooth Mic routing OFF — sirf phone mic chalega.", "ब्लूटूथ माइक बंद — फोन माइक चालू!")
                }
                "plugin_store" -> {
                    launch(c, Intent(c, PluginStoreActivity::class.java))
                    val cnt = PluginManager.list(c).size
                    "=" + m("Plugin Store khol diya ($cnt installed)!", "प्लगइन स्टोर खोल दिया ($cnt इंस्टॉल)!")
                }
                "creator_studio" -> {
                    val tab = a.optInt("tab", 0).coerceIn(0, 2)
                    val pr = a.optString("prompt")
                    val autoRun = a.optBoolean("auto_run", false)
                    launch(
                        c,
                        Intent(c, CreatorStudioActivity::class.java)
                            .putExtra("tab", tab)
                            .putExtra("prompt", pr)
                            .putExtra("autoRun", autoRun)
                    )
                    val label = when (tab) { 1 -> "Video (.mp4)"; 2 -> "Image"; else -> "Voice (.wav)" }
                    "=" + m("Creator Studio ($label) khol diya" + if (autoRun) " — bana raha hoon!" else "!", "क्रिएटर स्टूडियो ($label) खोल दिया!")
                }
                "vip_add" -> {
                    val nm = a.optString("name").trim()
                    if (VipAlerts.add(c, nm)) {
                        "=" + m("$nm ko VIP Alerts mein add kar diya! Ab phone lock ho tab bhi inka message bolkar bataunga.", "$nm को VIP में जोड़ दिया!")
                    } else {
                        "=" + m("$nm pehle se VIP list mein hai (ya naam galat hai).", "$nm पहले से VIP लिस्ट में है।")
                    }
                }
                "vip_remove" -> {
                    val nm = a.optString("name").trim()
                    if (VipAlerts.remove(c, nm)) "=" + m("$nm ko VIP list se hata diya.", "$nm को VIP लिस्ट से हटा दिया।")
                    else "!" + m("$nm VIP list mein nahi mila.", "$nm VIP लिस्ट में नहीं मिला।")
                }
                "vip_list" -> {
                    val list = VipAlerts.list(c)
                    if (list.isEmpty()) "=" + m("Abhi koi VIP contact nahi hai. Boliye: 'Mummy ko VIP mein add karo'!", "अभी कोई VIP कॉन्टैक्ट नहीं है।")
                    else "=" + m("VIP contacts: ${list.joinToString(", ")}", "VIP कॉन्टैक्ट्स: ${list.joinToString(", ")}")
                }
                "vip_reply" -> {
                    val body = a.optString("text").trim()
                    val ctx = VipAlerts.pending
                    if (ctx == null) {
                        "!" + m("Abhi koi active VIP message nahi hai.", "अभी कोई सक्रिय VIP मैसेज नहीं है।")
                    } else if (VipAlerts.replyToPending(c, body)) {
                        "=" + m("${ctx.sender} ko reply bhej diya: \"$body\"", "${ctx.sender} को रिप्लाई भेज दिया: \"$body\"")
                    } else {
                        VipAlerts.pending = null
                        run(c, JSONObject().put("type", if (ctx.appLabel == "SMS") "sms" else "whatsapp").put("target", ctx.sender).put("text", body), lang)
                    }
                }
                "volume_delta" -> {
                    val delta = a.optInt("delta", 15)
                    val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val mx = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val curPct = if (ContextTracker.lastVolume >= 0) ContextTracker.lastVolume
                    else (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / mx
                    val target = (curPct + delta).coerceIn(0, 100)
                    volume(c, target)
                    "=" + m("Volume $target percent kar diya.", "वॉल्यूम $target प्रतिशत कर दिया।")
                }
                "list_routines" -> {
                    "=" + m("PC Routines list screen par hai!", "PC रूटीन लिस्ट स्क्रीन पर है!") + DETAIL_SEP + Workflows.formatCustomList(c)
                }
                "run_routine" -> {
                    val name = a.optString("name", "morning")
                    val steps = Workflows.findStepsForRoutine(c, name)
                        ?: return "!" + m("'$name' routine nahi mila. 'routines dikhao' kaho ya Control Center mein add karo.", "'$name' रूटीन नहीं मिला।")
                    val logs = ArrayList<String>()
                    var firstSay = ""
                    for (step in steps) {
                        if (step == "__morning_brief") {
                            val (s, d) = Workflows.morningBrief(c, lang)
                            firstSay = s
                            logs.add(d)
                        } else {
                            val sub = Local.parse(step, lang, MemoryStore.getUserName(c))
                            val acts = sub?.optJSONArray("actions")
                            if (acts != null && acts.length() > 0) {
                                val r = run(c, acts.getJSONObject(0), lang)
                                logs.add("• $step → ${sayFor(listOf(r), "done")}")
                            } else if (sub != null) {
                                logs.add("• $step → ${sub.optString("say", "ok")}")
                            }
                        }
                    }
                    val sayOut = firstSay.ifBlank { m("'$name' routine chal gaya (${steps.size} steps)!", "'$name' रूटीन चल गया (${steps.size} स्टेप्स)!") }
                    val detailOut = logs.joinToString("\n")
                    Workflows.logRun(c, name, true, "${steps.size} steps completed")
                    "=" + sayOut + DETAIL_SEP + detailOut
                }
                "back" -> if (acc?.back() == true) "ok" else off()
                "home" -> if (acc?.home() == true) "ok" else off()
                "recents" -> if (acc?.recents() == true) "ok" else off()
                "notifications" -> if (acc?.notifications() == true) "ok" else off()
                "screenshot" -> if (acc?.screenshot() == true) "ok" else off()
                "lock" -> if (acc?.lock() == true) "ok" else off()
                "click" -> {
                    if (acc == null) off()
                    else when (acc.clickTextSafe(a.optString("text"))) {
                        "ok" -> "ok"
                        "blocked" -> "!" + m(
                            "Suraksha ke liye payment, UPI, buy ya account-delete button main khud nahi dabaunga — kripya aap khud check karke dabayein.",
                            "सुरक्षा के लिए पेमेंट, UPI या डिलीट जैसे बटन मैं खुद नहीं दबाऊँगा — कृपया आप खुद दबाएँ।"
                        )
                        else -> "!" + m("Screen par nahi mila", "स्क्रीन पर नहीं मिला")
                    }
                }
                "scroll" -> if (acc == null) off() else if (acc.scroll(a.optString("dir") != "up")) "ok" else "!" + m("Scroll nahi ho paya", "स्क्रॉल नहीं हो पाया")
                "reel_scroll" -> SocialPilot.startReelScroll(
                    c,
                    a.optString("app", "current"),
                    swipeUp = a.optString("dir", "down") != "up",
                    intervalSecRaw = a.optInt("interval_sec", 5),
                    single = a.optBoolean("single", false),
                    alert = { msg -> JarvisService.speakAlert?.invoke(msg); JarvisService.log?.invoke(msg) }
                )
                "reel_scroll_stop" -> {
                    SocialPilot.stop()
                    "=" + m("Reels/Shorts auto-scroll band kar diya!", "रील्स/शॉर्ट्स ऑटो-स्क्रॉल बंद कर दिया!")
                }
                "share_video_to_app" -> SocialPilot.launchVideoHandoff(
                    c,
                    a.optString("target", "instagram"),
                    a.optBoolean("auto_latest", false)
                )
                "type" -> {
                    val txt = a.optString("text")
                    if (txt.isNotBlank()) {
                        (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("sarvesh", txt))
                    }
                    if (acc == null) off()
                    else if (acc.typeText(txt)) "=" + m("Type kar diya!", "टाइप कर दिया!")
                    else "=" + m("Input box nahi mila — text clipboard par copy hai, paste kar do.", "इनपुट बॉक्स नहीं मिला — टेक्स्ट क्लिपबोर्ड पर कॉपी है, पेस्ट कर दीजिए।")
                }
                "read_screen", "screen_qa" -> {
                    if (acc == null) off()
                    else {
                        val q = a.optString("question")
                        val tapIt = a.optBoolean("tap_answer", false)
                        val ans = ScreenQa.answerLive(c, q, acc, lang, tapAnswerIfFound = tapIt)
                        "=" + if (ans.detail.isNotBlank()) "${ans.say}$DETAIL_SEP${ans.detail}" else ans.say
                    }
                }
                else -> "!" + m("Ye kaam mujhe nahi aata", "यह काम मुझे नहीं आता")
            }
        } catch (_: SecurityException) {
            "!" + m("Permission nahi hai, Permissions button dabao", "अनुमति नहीं है, परमिशन बटन दबाइए")
        } catch (_: Exception) {
            "!" + m("Ye nahi ho paya", "यह नहीं हो पाया")
        }
    }

    private fun call(c: Context, num: String, spk: Boolean, hi: Boolean): String {
        return try {
            val tm = c.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val ex = Bundle().apply { putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, spk) }
            tm.placeCall(Uri.fromParts("tel", num, null), ex)
            "ok"
        } catch (_: SecurityException) {
            "!" + (if (hi) "कॉल की अनुमति दीजिए" else "Call ki permission do")
        } catch (_: Exception) {
            launch(c, Intent(Intent.ACTION_CALL, Uri.fromParts("tel", num, null)))
            "ok"
        }
    }

    private fun torch(c: Context, on: Boolean): String {
        val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "!Flash nahi mila"
        cm.setTorchMode(id, on)
        return "ok"
    }

    private fun volume(c: Context, lvl: Int): String {
        val clamped = lvl.coerceIn(0, 100)
        ContextTracker.recordVolume(clamped)
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mx = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (clamped * mx / 100), AudioManager.FLAG_SHOW_UI)
        return "ok"
    }
}
