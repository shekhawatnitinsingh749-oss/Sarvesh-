package com.nitin.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Bina internet / bina API key ke turant chalne wale commands, scheduler, notes, math aur offline answers
object Local {
    private val fill = setOf(
        "open", "kholo", "khol", "kholna", "खोलो", "खोल", "खोलना", "ओपन", "chalu", "चालू", "start", "launch", "chalao", "chalaao", "चलाओ", "चला",
        "karo", "करो", "kar", "कर", "do", "दो", "dena", "de", "दे", "देना", "ko", "को", "app", "ऐप", "एप", "please", "pls", "ji", "जी",
        "mujhe", "मुझे", "mere", "मेरे", "liye", "लिए", "zara", "jara", "ज़रा", "जरा", "par", "pe", "per", "पर", "पे", "me", "mein", "main", "में", "से", "se",
        "ka", "ki", "ke", "का", "की", "के", "aur", "और", "search", "सर्च", "dhundo", "dhoondo", "ढूंढो", "ढूँढो", "khojo", "खोजो",
        "play", "प्ले", "dikhao", "दिखाओ", "video", "वीडियो", "videos", "call", "कॉल", "phone", "फोन", "lagao", "लगाओ", "laga", "लगा", "lagana", "dial",
        "kardo", "करदो", "hai", "है", "tha", "the", "to", "तो", "bhai", "yaar", "sarvesh", "सर्वेश", "jarvis", "जार्विस"
    )
    private val yesW = setOf(
        "haan", "han", "ha", "haa", "haanji", "yes", "yeah", "ok", "okay", "theek", "sahi", "bilkul",
        "kardo", "lagao", "laga", "bhejo", "kar", "karo", "do", "ji",
        "हाँ", "हां", "हा", "जी", "ठीक", "सही", "बिल्कुल", "करदो", "करो", "कर", "लगाओ", "लगा", "भेजो", "दो", "ओके"
    )
    private val noW = setOf(
        "nahi", "nahin", "nhi", "nai", "na", "no", "mat", "ruko", "ruk", "cancel", "galat", "band",
        "नहीं", "नही", "मत", "रुको", "रुक", "रद्द", "गलत", "बंद", "कैंसल"
    )
    private val ytRx = Regex("(you[ ]*tube|यू[ ]*ट्यूब|यु[ ]*ट्यूब|यूटूब|यू[ ]*टूब)", RegexOption.IGNORE_CASE)
    private val punct = Regex("[,.!?।]")
    private val devDigits = mapOf('०' to '0', '१' to '1', '२' to '2', '३' to '3', '४' to '4', '५' to '5', '६' to '6', '७' to '7', '८' to '8', '९' to '9')

    private fun normalizeDigits(s: String): String = buildString(s.length) {
        for (ch in s) append(devDigits[ch] ?: ch)
    }

    private fun words(t: String): List<String> = t.replace(punct, " ").split(Regex("\\s+")).filter { it.isNotBlank() }

    private fun rest(t: String, extra: Set<String> = emptySet()): String =
        words(t).filter { it !in fill && it !in extra }.joinToString(" ").trim()

    fun isNo(t: String): Boolean = words(t.lowercase(Locale.ROOT)).any { it in noW }

    fun isYes(t: String): Boolean {
        val w = words(t.lowercase(Locale.ROOT))
        return !w.any { it in noW } && w.any { it in yesW }
    }

    fun parse(raw: String, lang: String, userName: String = "", nowMs: Long = System.currentTimeMillis()): JSONObject? {
        val t0 = normalizeDigits(raw.lowercase(Locale.ROOT).trim())
        val t = ytRx.replace(t0, "youtube")
        if (t.isEmpty()) return null
        val hi = lang == "hi"
        val ok = if (hi) "ठीक है" else "Theek hai"
        val ws = words(t)
        val wordSet = ws.toSet()

        fun hasWord(vararg w: String): Boolean = w.any { x ->
            if (x.contains(' ')) t.contains(x) else x in wordSet
        }
        fun hasSub(vararg w: String): Boolean = w.any { t.contains(it) }
        fun act(type: String) = JSONObject().put("type", type)
        fun res(vararg a: JSONObject, say: String = ok, detail: String = ""): JSONObject {
            val arr = JSONArray(); a.forEach { arr.put(it) }
            val o = JSONObject().put("say", say).put("actions", arr).put("local", true)
            if (detail.isNotBlank()) o.put("detail", detail)
            return o
        }
        fun reply(say: String, detail: String = ""): JSONObject {
            val o = JSONObject().put("say", say).put("local", true)
            if (detail.isNotBlank()) o.put("detail", detail)
            return o
        }

        val digits = Regex("[0-9]+")

        // Pending confirmation ("X ko call/SMS/WhatsApp bhejun?"): handle yes/no first
        val pend = Pending.action
        if (pend != null) {
            if (nowMs - Pending.at < 90000) {
                if (isNo(t)) {
                    Pending.action = null
                    return reply(if (hi) "ठीक है, रद्द कर दिया।" else "Theek hai, radd kar diya.")
                }
                if (isYes(t)) {
                    Pending.action = null
                    pend.put("confirmed", true)
                    return res(pend, say = ok)
                }
            } else {
                Pending.action = null
            }
        }

        // Offline task list / clear / delete
        if (hasWord("list_tasks", "clear_tasks") ||
            (hasWord("task", "tasks", "schedule", "scheduled", "reminder", "reminders", "टास्क", "रिमाइंडर", "शेड्यूल") &&
                hasWord("list", "dikhao", "batao", "show", "kitne", "kya", "देखो", "दिखाओ", "बताओ", "कितने"))) {
            return res(act("list_tasks"), say = "")
        }
        if (hasWord("task", "tasks", "schedule", "reminder", "reminders", "टास्क", "रिमाइंडर") &&
            hasWord("clear", "saaf", "hatao", "delete", "mitao", "हटाओ", "डिलीट", "साफ", "मिटाओ")) {
            val idx = digits.find(t)?.value?.toIntOrNull()
            return if (idx != null && !hasWord("all", "sab", "saare", "sare", "सभी", "सारे", "सब")) {
                res(act("delete_task").put("index", idx), say = "")
            } else {
                res(act("clear_tasks"), say = ok)
            }
        }

        // Offline natural-language scheduler (no API key needed!)
        parseSchedule(t, ws, raw, nowMs, hi)?.let { sched ->
            return res(sched, say = "")
        }

        // Offline personal memory: user name & notes
        val nameSet = Regex("(?:mera naam|my name is|मेरा नाम)\\s+([\\p{L}]+)(?:\\s+(?:hai|है))?", RegexOption.IGNORE_CASE).find(raw.trim())
        if (nameSet != null && !hasWord("kya", "what", "क्या")) {
            val nm = nameSet.groupValues[1].trim()
            if (nm.length in 2..30) return res(act("set_name").put("name", nm), say = "")
        }
        if (hasWord("mera naam kya", "what is my name", "मेरा नाम क्या")) {
            return res(act("get_name"), say = "")
        }
        if ((hasWord("note", "notes", "नोट", "नोट्स")) && hasWord("clear", "sab", "saare", "sare", "delete", "hatao", "mitao", "हटाओ", "डिलीट", "साफ")) {
            val idx = digits.find(t)?.value?.toIntOrNull()
            return if (idx != null && !hasWord("all", "sab", "saare", "sare", "सभी", "सारे", "सब")) {
                res(act("note_delete").put("index", idx), say = "")
            } else {
                res(act("note_clear"), say = "")
            }
        }
        if ((hasWord("note", "notes", "नोट", "नोट्स")) && hasWord("dikhao", "show", "list", "padho", "batao", "kya", "दिखाओ", "पढ़ो", "बताओ") && !hasWord("open", "kholo", "खोलो")) {
            return res(act("note_list"), say = "")
        }
        val noteAdd = Regex("(?:yaad rakho|remember that|remember|note likho|note banao|save note|add note|याद रखो|नोट लिखो|नोट सेव करो)\\s+(?:ki|कि|that)?\\s*(.+)", RegexOption.IGNORE_CASE).find(raw.trim())
        if (noteAdd != null) {
            val body = noteAdd.groupValues[1].trim()
            if (body.isNotBlank()) return res(act("note_add").put("text", body), say = "")
        }

        // Immediate SMS / WhatsApp ("Rahul ko whatsapp bhejo hello")
        val waW = hasSub("whatsapp", "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सऐप", "व्हाट्सअप")
        val hasTimeHint = hasWord("kal", "कल", "parso", "परसों", "baad", "बाद", "baje", "बजे", "roz", "रोज", "daily")
        if ((waW || hasWord("message", "msg", "मैसेज", "sms", "एसएमएस")) && !hasTimeHint) {
            val iKo = ws.indexOfFirst { it == "ko" || it == "को" }
            val verbs = setOf("bhejo", "bhej", "भेजो", "भेज", "likho", "लिखो", "send", "सेंड", "karo", "करो")
            val iVerb = ws.indexOfFirst { it in verbs }
            if (iKo > 0 && iVerb > iKo) {
                val target = ws.subList(0, iKo).filter { it !in fill }.joinToString(" ")
                var tw = ws.subList(iVerb + 1, ws.size)
                if (tw.isNotEmpty() && tw[0] in setOf("ki", "कि", "ke", "के", "that")) tw = tw.drop(1)
                val text = tw.joinToString(" ")
                if (target.isNotBlank() && text.isNotBlank()) {
                    return res(act(if (waW) "whatsapp" else "sms").put("target", target).put("text", text))
                }
            }
        }

        // Torch / flashlight
        if (hasWord("torch", "flashlight", "flash", "tarch", "टॉर्च", "टार्च", "फ्लैश")) {
            val off = hasWord("off", "band", "बंद", "बन्द", "bujha", "बुझा")
            return res(act("torch").put("on", !off))
        }

        // Volume
        if (hasWord("volume", "awaaz", "sound", "वॉल्यूम", "आवाज", "आवाज़") && !hasWord("badlo", "change", "chuno", "test")) {
            val n = digits.find(t)?.value?.take(3)?.toIntOrNull()
            val lvl = n ?: when {
                hasWord("mute", "zero", "band", "बंद", "म्यूट") -> 0
                hasWord("full", "max", "badha", "badhao", "zyada", "फुल", "बढ़ाओ", "बढ़ा", "ज्यादा") -> 100
                hasWord("kam", "down", "ghata", "ghatao", "कम", "घटाओ", "घटा") -> 30
                else -> 60
            }
            return res(act("volume").put("level", lvl.coerceIn(0, 100)))
        }

        // Timer
        if (hasWord("timer", "टाइमर")) {
            val n = digits.find(t)?.value?.toIntOrNull() ?: return null
            val sec = if (hasSub("second", "sec", "सेकंड")) n else if (hasSub("ghant", "hour", "घंट")) n * 3600 else n * 60
            return res(act("timer").put("seconds", sec))
        }

        // Alarm
        if (hasWord("alarm", "अलार्म")) {
            val m = Regex("([0-9]{1,2})(?:[:.]([0-9]{2}))?").find(t) ?: return null
            var h = m.groupValues[1].toInt()
            val mi = m.groupValues[2].toIntOrNull() ?: 0
            if (hasWord("pm", "shaam", "sham", "raat", "rat", "dopahar", "शाम", "रात", "दोपहर") && h < 12) h += 12
            if (hasWord("am", "subah", "सुबह") && h == 12) h = 0
            return res(act("alarm").put("hour", h % 24).put("minute", mi.coerceIn(0, 59)))
        }

        // Device info / status
        if (hasWord("ram", "storage", "memory", "space", "phone info", "device info", "device status", "system info", "स्टोरेज", "रैम", "मेमोरी")) {
            return res(act("device_info"), say = "")
        }

        // Battery, time, date
        if (hasWord("battery", "charging", "बैटरी")) return res(act("battery"), say = "")
        if (hasSub("kitne baje", "कितने बजे", "time kya", "what time", "टाइम क्या") || t == "time" || t == "samay" || t == "समय") {
            return res(act("time"), say = "")
        }
        if (hasSub("tarikh", "तारीख", "date kya", "aaj kya din", "आज क्या दिन", "today date", "what date") || t == "date") {
            return res(act("date"), say = "")
        }

        // Accessibility screen actions
        if (hasSub("screenshot", "स्क्रीनशॉट", "स्क्रीन शॉट")) return res(act("screenshot"))
        if (hasSub("lock kar", "लॉक कर", "screen lock", "स्क्रीन लॉक", "phone lock")) return res(act("lock"))
        if (hasSub("screen padh", "read screen", "स्क्रीन पढ़", "स्क्रीन पढ")) return res(act("read_screen"), say = "")
        if (hasWord("scroll", "स्क्रॉल")) return res(act("scroll").put("dir", if (hasWord("up", "upar", "ऊपर")) "up" else "down"))
        if (hasWord("tap", "click", "क्लिक", "टैप")) {
            val q = rest(t, setOf("tap", "click", "क्लिक", "टैप"))
            if (q.isNotBlank()) return res(act("click").put("text", q))
        }
        val typeM = Regex("^(?:type|likho|लिखो)\\s+(.+)", RegexOption.IGNORE_CASE).find(raw.trim())
        if (typeM != null && !waW && !hasWord("note", "notes", "message", "sms")) {
            val txt = typeM.groupValues[1].trim()
            if (txt.isNotBlank()) return res(act("type").put("text", txt))
        }

        // Call answer / end
        val callW = hasWord("call", "कॉल", "phone", "फोन")
        if (callW && hasWord("uthao", "utha", "receive", "answer", "उठाओ", "उठा", "रिसीव")) return res(act("answer_call"))
        if (callW && hasWord("kaato", "kaat", "reject", "disconnect", "end", "काटो", "काट")) return res(act("end_call"))

        // Music / media control
        if (hasWord("gaana", "gana", "गाना", "music", "म्यूजिक", "song", "गाने") && !t.contains("youtube")) {
            val cmd = when {
                hasWord("roko", "rok", "pause", "ruk", "stop", "band", "रोको", "रुको", "बंद") -> "pause"
                hasWord("agla", "next", "dusra", "अगला", "दूसरा") -> "next"
                hasWord("pichla", "previous", "prev", "पिछला") -> "prev"
                hasWord("chalu", "play", "chalao", "bajao", "resume", "चालू", "बजाओ", "चलाओ") -> "play"
                else -> null
            }
            if (cmd != null) return res(act("media").put("cmd", cmd))
        }

        // YouTube
        if (t.contains("youtube")) {
            val q = rest(t, setOf("youtube", "gaana", "गाना"))
            return if (q.isNotBlank()) res(act("youtube_search").put("query", q)) else res(act("open_app").put("name", "youtube"))
        }

        // Navigation
        if (hasWord("navigate", "नेविगेट", "raasta", "रास्ता", "directions", "route") || hasSub("kaise jaun", "कैसे जाऊं")) {
            val q = rest(t, setOf("navigate", "नेविगेट", "raasta", "रास्ता", "directions", "route", "kaise", "jaun", "जाऊं", "जाऊँ", "कैसे", "batao", "बताओ", "bata", "बता"))
            if (q.isNotBlank()) return res(act("navigate").put("place", q))
        }

        // Web search
        val searchW = hasWord("search", "सर्च", "dhundo", "dhoondo", "ढूंढो", "ढूँढो", "khojo", "खोजो")
        val openWd = hasWord("open", "kholo", "khol", "खोलो", "खोल", "ओपन", "launch")
        if (searchW || (hasWord("google", "गूगल") && !openWd)) {
            val q = rest(t, setOf("google", "गूगल"))
            if (q.isNotBlank()) return res(act("web_search").put("query", q))
        }

        // Settings shortcuts
        val pg = when {
            hasWord("wifi", "wi-fi", "वाईफाई", "वाई-फाई") || hasSub("वाई फाई") -> "wifi"
            hasWord("bluetooth", "ब्लूटूथ") -> "bluetooth"
            hasWord("hotspot", "हॉटस्पॉट") -> "hotspot"
            hasWord("location", "gps", "लोकेशन") -> "location"
            hasWord("airplane", "एयरप्लेन") || hasSub("flight mode") -> "airplane"
            hasWord("brightness", "display", "डिस्प्ले") -> "display"
            hasSub("battery saver") -> "battery"
            hasSub("sound setting") -> "sound"
            else -> null
        }
        if (pg != null && !hasSub("hack")) return res(act("settings").put("page", pg))

        // Short direct call ("Rahul ko call", "9876543210 dial")
        if ((callW || hasWord("dial")) && !hasTimeHint) {
            val d = t.filter { it.isDigit() || it == '+' }
            val target = if (d.count { it.isDigit() } >= 5) d else rest(t)
            if (target.isBlank() || target.split(' ').size > 3) return null
            return res(act("call").put("target", target).put("speaker", true))
        }

        // Navigation global actions (word-boundary safe!)
        if (hasWord("notification", "notifications", "नोटिफिकेशन")) return res(act("notifications"))
        if (hasWord("recent", "recents", "रिसेंट")) return res(act("recents"))
        if (t == "home" || hasSub("home screen", "होम स्क्रीन") || t == "होम") return res(act("home"))
        if (hasWord("back", "wapas", "peeche", "वापस", "पीछे") && ws.size <= 3) return res(act("back"))

        // Open app (keep before math/knowledge when explicit open command given)
        if (hasWord("open", "kholo", "khol", "खोलो", "खोल", "ओपन", "chalu", "चालू", "launch", "chalao", "चलाओ")) {
            val nm = rest(t)
            if (nm.isNotBlank() && nm.split(' ').size <= 3 && !hasWord("python", "kotlin", "java", "javascript", "git", "linux")) {
                return res(act("open_app").put("name", nm))
            }
        }

        // Safe offline calculator & unit conversion
        OfflineMath.tryEvaluate(raw, lang)?.let { (say, det) ->
            return reply(say, det)
        }

        // Built-in offline knowledge, tutor, help, safety refusal & everyday chat
        OfflineKnowledge.answer(raw, lang, userName)?.let { (say, det) ->
            return reply(say, det)
        }

        return null
    }

    // Offline scheduler: handles relative ("5 minute baad"), absolute ("kal subah 7 baje"), daily ("roz"), weekly ("har somvar")
    private fun parseSchedule(t: String, ws: List<String>, raw: String, nowMs: Long, hi: Boolean): JSONObject? {
        val wordSet = ws.toSet()
        fun has(vararg w: String) = w.any { it in wordSet }

        val remindTrigger = has("yaad", "remember", "remind", "reminder", "याद", "रिमाइंड", "रिमाइंडर")
        val waW = t.contains("whatsapp") || t.contains("व्हाट्सएप") || t.contains("व्हाट्सऐप")
        val smsW = has("sms", "message", "msg", "मैसेज", "एसएमएस")
        val isPostRemind = has("instagram", "insta", "facebook", "fb", "reel", "post", "इंस्टाग्राम", "फेसबुक")
        val isSchedCue = has("baad", "बाद", "kal", "कल", "parso", "परसों", "roz", "रोज", "daily", "weekly", "har", "हर", "baje", "बजे", "at")

        if (!isSchedCue) return null
        if (!remindTrigger && !waW && !smsW && !isPostRemind) return null
        // Avoid hijacking "alarm" commands
        if (has("alarm", "अलार्म") && !remindTrigger) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        var repeat = ""
        var matchedTime = false

        // 1. Relative delay: "5 minute baad" / "2 ghante baad" / "30 sec baad"
        val relM = Regex("([0-9]+)\\s*(sec|second|seconds|सेकंड|min|minute|minutes|मिनट|hr|hrs|hour|hours|ghanta|ghante|घंटा|घंटे)\\s*(?:baad|बाद|mein|me|in)").find(t)
        if (relM != null) {
            val n = relM.groupValues[1].toIntOrNull() ?: return null
            val u = relM.groupValues[2]
            val addMs = when {
                u.startsWith("sec") || u == "सेकंड" -> n * 1000L
                u.startsWith("min") || u == "मिनट" -> n * 60_000L
                else -> n * 3_600_000L
            }
            cal.timeInMillis = nowMs + addMs
            matchedTime = true
        } else {
            // 2. Day / Repeat offset
            val weekMap = mapOf(
                "somvar" to Calendar.MONDAY, "monday" to Calendar.MONDAY, "mon" to Calendar.MONDAY, "सोमवार" to Calendar.MONDAY,
                "mangalvar" to Calendar.TUESDAY, "mangalwar" to Calendar.TUESDAY, "tuesday" to Calendar.TUESDAY, "tue" to Calendar.TUESDAY, "मंगलवार" to Calendar.TUESDAY,
                "budhvar" to Calendar.WEDNESDAY, "budhwar" to Calendar.WEDNESDAY, "wednesday" to Calendar.WEDNESDAY, "wed" to Calendar.WEDNESDAY, "बुधवार" to Calendar.WEDNESDAY,
                "guruvar" to Calendar.THURSDAY, "guruwar" to Calendar.THURSDAY, "thursday" to Calendar.THURSDAY, "thu" to Calendar.THURSDAY, "गुरुवार" to Calendar.THURSDAY,
                "shukravar" to Calendar.FRIDAY, "shukrawar" to Calendar.FRIDAY, "friday" to Calendar.FRIDAY, "fri" to Calendar.FRIDAY, "शुक्रवार" to Calendar.FRIDAY,
                "shanivar" to Calendar.SATURDAY, "shaniwar" to Calendar.SATURDAY, "saturday" to Calendar.SATURDAY, "sat" to Calendar.SATURDAY, "शनिवार" to Calendar.SATURDAY,
                "ravivar" to Calendar.SUNDAY, "raviwar" to Calendar.SUNDAY, "sunday" to Calendar.SUNDAY, "sun" to Calendar.SUNDAY, "रविवार" to Calendar.SUNDAY
            )
            if (has("roz", "roj", "daily", "everyday", "रोज", "रोज़")) {
                repeat = "daily"
            } else if (has("har", "every", "weekly", "हर")) {
                val dayKey = ws.firstOrNull { it in weekMap }
                if (dayKey != null) {
                    repeat = "weekly"
                    val targetDow = weekMap[dayKey]!!
                    val curDow = cal.get(Calendar.DAY_OF_WEEK)
                    val delta = (targetDow - curDow + 7) % 7
                    cal.add(Calendar.DAY_OF_YEAR, delta)
                }
            } else if (has("parso", "परसों")) {
                cal.add(Calendar.DAY_OF_YEAR, 2)
            } else if (has("kal", "कल", "tomorrow")) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }

            // 3. Time of day: "7 baje", "7:30 pm", "subah 8", "shaam 6 baje"
            val tm = Regex("([0-9]{1,2})(?:[:.]([0-9]{2}))?\\s*(am|pm|baje|बजे)?").find(t)
            if (tm != null && (tm.groupValues[3].isNotEmpty() || has("baje", "बजे", "am", "pm", "subah", "shaam", "sham", "raat", "dopahar", "सुबह", "शाम", "रात", "दोपहर"))) {
                var hr = tm.groupValues[1].toIntOrNull() ?: return null
                val mi = tm.groupValues[2].toIntOrNull() ?: 0
                if (hr in 0..23 && mi in 0..59) {
                    val isPm = tm.groupValues[3] == "pm" || has("pm", "shaam", "sham", "raat", "rat", "dopahar", "शाम", "रात", "दोपहर")
                    val isAm = tm.groupValues[3] == "am" || has("am", "subah", "सुबह")
                    if (isPm && hr < 12) hr += 12
                    if (isAm && hr == 12) hr = 0
                    cal.set(Calendar.HOUR_OF_DAY, hr)
                    cal.set(Calendar.MINUTE, mi)
                    if (cal.timeInMillis <= nowMs + 20_000L) {
                        cal.add(Calendar.DAY_OF_YEAR, if (repeat == "weekly") 7 else 1)
                    }
                    matchedTime = true
                }
            }
        }

        if (!matchedTime) return null

        val whenStr = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).format(Date(cal.timeInMillis))
        val task = JSONObject()

        if (waW || smsW) {
            val iKo = ws.indexOfFirst { it == "ko" || it == "को" }
            val verbs = setOf("bhejo", "bhej", "भेजो", "भेज", "likho", "लिखो", "send", "सेंड", "karo", "करो")
            val iVerb = ws.indexOfFirst { it in verbs }
            if (iKo > 0 && iVerb > iKo) {
                val timeSkip = setOf("kal", "कल", "parso", "परसों", "aaj", "आज", "subah", "सुबह", "shaam", "sham", "शाम", "raat", "रात", "baje", "बजे", "roz", "रोज", "daily", "am", "pm", "har", "हर", "ko", "को", "whatsapp", "sms", "message", "msg", "मैसेज", "व्हाट्सएप", "व्हाट्सऐप")
                val target = ws.subList(0, iKo).filter { it !in fill && it !in timeSkip && !it.all { c -> c.isDigit() || c == ':' } }.joinToString(" ")
                var tw = ws.subList(iVerb + 1, ws.size)
                if (tw.isNotEmpty() && tw[0] in setOf("ki", "कि", "ke", "के", "that")) tw = tw.drop(1)
                val body = tw.joinToString(" ").trim()
                if (target.isNotBlank() && body.isNotBlank()) {
                    task.put("type", if (waW) "whatsapp" else "sms").put("target", target).put("text", body)
                    if (repeat.isNotEmpty()) task.put("repeat", repeat)
                    return JSONObject().put("type", "schedule").put("when", whenStr).put("task", task)
                }
            }
            return null
        }

        // Extract reminder text after "yaad dilao / remind me / ki"
        val rBody = Regex("(?:yaad dilao|yaad dila dena|yaad dilana|remind me to|remind me|remind|याद दिलाओ|याद दिलाना|रिमाइंड करो)\\s+(?:ki|कि|to|that)?\\s*(.+)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.groupValues?.get(1)?.trim()
            ?.ifBlank { null }
            ?: raw.trim()

        task.put("type", "remind")
            .put("title", if (hi) "सर्वेश रिमाइंडर" else "Sarvesh Reminder")
            .put("text", rBody)
        if (repeat.isNotEmpty()) task.put("repeat", repeat)
        if (has("instagram", "insta", "इंस्टाग्राम")) task.put("app", "Instagram")
        else if (has("facebook", "fb", "फेसबुक")) task.put("app", "Facebook")

        return JSONObject().put("type", "schedule").put("when", whenStr).put("task", task)
    }
}
