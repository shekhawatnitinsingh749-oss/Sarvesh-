package com.nitin.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Bina internet / bina API key ke turant chalne wale commands, smart messaging drafts, scheduler, notes, math aur offline answers
object Local {
    private val fill = setOf(
        "open", "kholo", "khol", "kholna", "खोलो", "खोल", "खोलना", "ओपन", "chalu", "चालू", "start", "launch", "chalao", "chalaao", "चलाओ", "चला",
        "karo", "करो", "kar", "कर", "do", "दो", "dena", "de", "दे", "देना", "ko", "को", "app", "ऐप", "एप", "please", "pls", "ji", "जी",
        "mujhe", "मुझे", "mere", "मेरे", "mera", "मेरा", "liye", "लिए", "zara", "jara", "ज़रा", "जरा", "par", "pe", "per", "पर", "पे", "me", "mein", "main", "में", "से", "se",
        "ka", "ki", "ke", "का", "की", "के", "aur", "और", "search", "सर्च", "dhundo", "dhoondo", "ढूंढो", "ढूँढो", "khojo", "खोजो",
        "play", "प्ले", "dikhao", "दिखाओ", "video", "वीडियो", "videos", "call", "कॉल", "phone", "फोन", "lagao", "लगाओ", "laga", "लगा", "lagana", "dial",
        "kardo", "करदो", "hai", "है", "tha", "the", "to", "तो", "ek", "एक", "bhai", "भाई", "yaar", "यार", "dost", "दोस्त", "bro", "sir", "arre", "are", "अरे", "oye", "sun", "suno", "सुनो", "sarvesh", "सर्वेश", "jarvis", "जार्विस"
    )
    private val yesW = setOf(
        "haan", "han", "ha", "haa", "haanji", "yes", "yeah", "ok", "okay", "theek", "sahi", "bilkul",
        "kardo", "lagao", "laga", "bhejo", "bhej", "send", "kar", "karo", "do", "ji",
        "हाँ", "हां", "हा", "जी", "ठीक", "सही", "बिल्कुल", "करदो", "करो", "कर", "लगाओ", "लगा", "भेजो", "भेज", "सेंड", "दो", "ओके"
    )
    private val noW = setOf(
        "nahi", "nahin", "nhi", "nai", "na", "no", "mat", "ruko", "ruk", "cancel", "chhodo", "galat", "band",
        "नहीं", "नही", "मत", "रुको", "रुक", "रद्द", "गलत", "बंद", "कैंसल", "छोड़ो"
    )
    private val ytRx = Regex("(you[ ]*tube|यू[ ]*ट्यूब|यु[ ]*ट्यूब|यूटूब|यू[ ]*टूब)", RegexOption.IGNORE_CASE)
    private val punct = Regex("[,.!?।]")
    private val devDigits = mapOf('०' to '0', '१' to '1', '२' to '2', '३' to '3', '४' to '4', '५' to '5', '६' to '6', '७' to '7', '८' to '8', '९' to '9')

    private val msgNoise = fill + setOf(
        "message", "msg", "massage", "massege", "masej", "meseg", "sandesh", "sms", "text",
        "whatsapp", "whatsup", "watsapp", "bhejo", "bhej", "bhejna", "likho", "likh", "send", "karna",
        "मैसेज", "मेसेज", "संदेश", "एसएमएस", "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सऐप", "व्हाट्सअप", "भेजो", "भेज", "भेजना", "लिखो", "सेंड", "करना", "है"
    )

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

    fun parse(
        raw: String,
        lang: String,
        userName: String = "",
        nowMs: Long = System.currentTimeMillis(),
        defaultMsgChannel: String = "whatsapp"
    ): JSONObject? {
        val normRaw = VoiceFix.normalize(raw)
        val t0 = normalizeDigits(normRaw.lowercase(Locale.ROOT).trim())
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

        // 1. Multi-turn message draft ("bhai Ravi ko message karo" -> user speaks the body next!)
        val draft = Pending.draft
        if (draft != null) {
            if (nowMs - draft.at < 90_000L) {
                if (isNo(t) && ws.size <= 3) {
                    Pending.draft = null
                    return reply(if (hi) "ठीक है, मैसेज रद्द कर दिया।" else "Theek hai, message radd kar diya.")
                }
                // Ignore if user explicitly asks an unrelated hardware command like torch off
                val isChannelSwitch = ws.size <= 2 && (hasSub("whatsapp", "व्हाट्सएप", "व्हाट्सऐप") || hasWord("sms", "एसएमएस"))
                if (isChannelSwitch) {
                    val ch = if (hasSub("whatsapp", "व्हाट्सएप", "व्हाट्सऐप")) "whatsapp" else "sms"
                    Pending.draft = draft.copy(channel = ch, at = nowMs)
                    val chName = if (ch == "whatsapp") "WhatsApp" else "SMS"
                    return reply(if (hi) "ठीक है, ${draft.target} को $chName पर क्या भेजूँ?" else "Theek hai, ${draft.target} ko $chName par kya bhejun?")
                }
                Pending.draft = null
                val body = raw.trim()
                if (body.isNotBlank()) {
                    return res(act(draft.channel).put("target", draft.target).put("text", body), say = "")
                }
            } else {
                Pending.draft = null
            }
        }

        // 1b. Active VIP Urgent Message follow-up (works right after locked-screen spoken alert!)
        val vip = VipAlerts.pending
        if (vip != null) {
            if (nowMs - vip.at < 90_000L) {
                if (isNo(t) || hasWord("ignore", "chhodo", "baad", "इग्नोर", "छोड़ो")) {
                    VipAlerts.pending = null
                    return reply(if (hi) "ठीक है, ${vip.sender} का मैसेज इग्नोर कर दिया।" else "Theek hai, ${vip.sender} ka message ignore kar diya.")
                }
                if (hasWord("call", "कॉल", "phone", "फोन")) {
                    VipAlerts.pending = null
                    return res(act("call").put("target", vip.sender).put("confirmed", true), say = "")
                }
                val vipRep = Regex("^(?:reply|jawab|answer|bol\\s+do|kah\\s+do|keh\\s+do|bhej\\s+do|रिप्लाई|जवाब)(?:\\s+(?:karo|do|bhejo|de|करो|दो|भेजो))?\\s*[:\\-]?\\s*(.+)", RegexOption.IGNORE_CASE).find(raw.trim())
                if (vipRep != null) {
                    val body = vipRep.groupValues[1].trim()
                    if (body.isNotBlank()) {
                        return res(act("vip_reply").put("text", body), say = "")
                    }
                }
            } else {
                VipAlerts.pending = null
            }
        }

        // 2. Pending confirmation ("X ko call/SMS/WhatsApp bhejun?"): handle yes/no or channel switch first
        val pend = Pending.action
        if (pend != null) {
            if (nowMs - Pending.at < 90_000L) {
                if (isNo(t)) {
                    Pending.action = null
                    return reply(if (hi) "ठीक है, रद्द कर दिया।" else "Theek hai, radd kar diya.")
                }
                val swSms = (hasWord("sms", "एसएमएस") && (pend.optString("type") == "whatsapp"))
                val swWa = (hasSub("whatsapp", "व्हाट्सएप", "व्हाट्सऐप") && (pend.optString("type") == "sms"))
                if (swSms || swWa) {
                    val newType = if (swSms) "sms" else "whatsapp"
                    pend.put("type", newType)
                    pend.put("confirmed", true)
                    Pending.action = null
                    return res(pend, say = ok)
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

        // 3. Offline task list / clear / delete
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

        // 3b. Task Box, Independent Edge Sidebar & StreakPilot controls
        if (hasSub("task box", "streak box", "task dashboard")) {
            return res(act("task_box"), say = "")
        }
        if (hasSub("sidebar", "floating bar", "edge bar")) {
            return if (hasWord("off", "band", "stop", "hide", "hato", "hatao", "बंद", "हटाओ")) {
                res(act("sidebar_off"), say = "")
            } else {
                res(act("sidebar_on"), say = "")
            }
        }
        if ((hasWord("pilot", "game", "streak", "duolingo", "matiks") && hasWord("stop", "band", "roko", "rok", "off", "बंद", "रोको"))) {
            return res(act("pilot_stop"), say = "")
        }

        // 3c. Human Companion PA: Mirror Eye (front camera), Unlock Greeting, Daily Brief, Emails & Apna/WorkIndia Jobs
        if (hasSub("dekho main kya kar", "samne dekho", "mujhe dekho", "human look", "mirror eye", "camera se dekho", "सामने देखो", "मुझे देखो")) {
            return res(act("human_look"), say = "")
        }
        if (hasSub("unlock greeting", "hello greeting", "phone khulte hi")) {
            return res(act("human_unlock").put("enabled", !hasWord("off", "band", "disable", "बंद")), say = "")
        }
        if (hasSub("daily brief", "mera brief", "brief sunao", "aaj kya aaya", "subah ki report", "phone update", "mera update", "आज क्या आया")) {
            return res(act("daily_brief"), say = "")
        }
        // 3c2. Anti-Theft Face Guard, Intruder Photos, Siren & Live GPS Location
        if (hasSub("anti theft", "anti-theft", "security guard", "face guard", "chor guard", "chor ki photo", "chor photo", "intruder", "phone chori", "chori ho", "face lock")) {
            return res(act("security_guard"), say = "")
        }
        if ((hasWord("siren", "सायरन") && hasWord("band", "stop", "off", "roko", "बंद", "रोको")) || hasSub("stop alarm", "alarm band")) {
            return res(act("siren_off"), say = "")
        }
        if (hasWord("siren", "सायरन") || (hasWord("alarm", "अलार्म") && hasWord("bajao", "ring", "loud", "बजाओ"))) {
            return res(act("siren_on"), say = "")
        }
        if (hasSub("meri location", "phone location", "phone kahan", "locate phone", "gps location", "current location", "mera phone kahan", "लोकेशन बताओ", "फोन कहाँ")) {
            return res(act("get_location"), say = "")
        }

        // 3d. Smart Email Search ("mail mein saare upwork ke e-mail lakar do", "gmail par invoice search karo", "upwork ke mails dikhao")
        val hasMailWord = hasWord("email", "emails", "e-mail", "e-mails", "gmail", "mail", "mails", "ईमेल", "मेल")
        if (hasMailWord && (hasWord("batao", "dikhao", "show", "read", "check", "kitne", "kya", "mere", "new", "naye", "aaya", "aaye", "search", "dhundo", "khojo", "laao", "lao", "nikalo", "find", "list", "बताओ", "दिखाओ", "कितने", "आए", "सर्च", "ढूंढो", "लाकर", "लाओ", "निकालो") || hasSub("lakar do", "la kar do", "rakh do", "rak de", "rakh de", "screen par"))) {
            val mailNoise = fill + setOf(
                "email", "emails", "e-mail", "e-mails", "gmail", "mail", "mails", "ईमेल", "मेल",
                "saare", "sare", "sab", "sabhi", "all", "new", "naye", "batao", "dikhao", "show", "read",
                "check", "kitne", "kya", "search", "dhundo", "khojo", "laao", "lao", "lakar", "la", "kar",
                "nikalo", "find", "list", "from", "with", "screen", "rakh", "rak", "vo", "wo", "woh", "ye",
                "yah", "de", "do", "hai", "hain", "aaya", "aaye", "mai", "mein", "me", "bhi", "inbox", "in",
                "बताओ", "दिखाओ", "कितने", "आए", "सर्च", "ढूंढो", "लाकर", "लाओ", "निकालो", "सारे", "सभी"
            )
            val mailQuery = normRaw.lowercase(Locale.ROOT)
                .replace(Regex("e-mails?"), "email")
                .replace(punct, " ")
                .split(Regex("\\s+"))
                .filter { it.length >= 2 && it !in mailNoise }
                .joinToString(" ")
                .trim()
            return if (mailQuery.isNotBlank()) {
                res(act("email_search").put("query", mailQuery), say = "")
            } else {
                res(act("email_inbox"), say = "")
            }
        }
        if ((hasWord("apna", "workindia", "job", "jobs", "जॉब") &&
                hasWord("batao", "dikhao", "show", "available", "alert", "alerts", "notification", "aaya", "aaye", "koi", "kya", "check", "बताओ", "दिखाओ", "आई", "आए")) &&
            !hasWord("search", "dhundo", "khojo", "सर्च", "ढूंढो", "hr", "resume", "cover", "interview")) {
            return res(act("jobs_inbox"), say = "")
        }

        // 3e. Generic in-app search ("whatsapp mein ravi search karo", "workindia mein driver dhundo", "apna mein helper lakar do")
        val appSearchRx = Regex(
            "^([a-zA-Z][a-zA-Z0-9 ]{1,18}?)\\s+(?:mein|me|mai|par|pe|in)\\s+(.+?)\\s+(?:search|dhundo|dhoondo|khojo|lakar\\s+do|la\\s+kar\\s+do|lao|laao|dikhao|nikalo)(?:\\s+(?:karo|kar|do|de))?$",
            RegexOption.IGNORE_CASE
        )
        appSearchRx.find(normRaw.trim())?.let { m ->
            val appName = m.groupValues[1].trim()
            val aLow = appName.lowercase(Locale.ROOT)
            val q = m.groupValues[2].trim().replace(Regex("^(?:saare|sare|sab|all)\\s+", RegexOption.IGNORE_CASE), "").trim()
            val skipApps = setOf("youtube", "google", "mail", "gmail", "email", "naukri", "linkedin", "indeed", "internshala", "duolingo", "matiks", "spotify", "screen", "chat", "claude", "chatgpt")
            if (aLow !in skipApps && q.length >= 2 && !aLow.contains("mail")) {
                return res(act("app_search").put("app", appName).put("query", q), say = "")
            }
        }
        DailyBrief.humanCheckInReply(normRaw, userName, lang)?.let { warmReply ->
            return reply(warmReply)
        }

        // 4. Offline natural-language scheduler (no API key needed!)
        val isTeachPhrase = t.startsWith("jab main") || t.startsWith("whenever i say") || t.startsWith("जब मैं") ||
            t.startsWith("seekho") || t.startsWith("sikho") || t.startsWith("सीखो")
        if (!isTeachPhrase) {
            parseSchedule(t, ws, normRaw, nowMs, hi)?.let { sched ->
                return res(sched, say = "")
            }
        }

        // 4b. Immediate Duolingo / Matiks daily streak launch (skip pure informational questions like "duolingo kya hai")
        val hasDuo = hasSub("duolingo")
        val hasMat = hasSub("matiks")
        val isQuestionAboutApp = hasWord("kya", "kaise", "kyun", "kaisa", "what", "how", "why", "review", "about", "क्या", "कैसे", "क्यों") &&
            !hasWord("khelo", "khel", "play", "open", "kholo", "start", "streak", "strike", "puri", "poori", "खेलो", "खोलो")
        if ((hasDuo || hasMat) && !isQuestionAboutApp && !hasSub("open_app") && !hasWord("uninstall", "delete")) {
            val apps = mutableListOf<String>()
            if (hasDuo) apps.add("duolingo")
            if (hasMat) apps.add("matiks")
            return res(act("streak_play").put("apps", apps.joinToString(",")), say = "")
        }
        // 4c. Bulletproof Game Auto-Play routing (NEVER falls through to AI refusal!)
        val isMakeGame = hasWord("banao", "bana", "banani", "banana", "create", "build", "make", "code", "download", "install", "uninstall", "delete", "बनाओ", "बनाना")
        val isStopGame = hasWord("band", "stop", "roko", "rok", "off", "बंद", "रोको")
        val isMusicPlay = hasWord("song", "songs", "gaana", "gana", "music", "spotify", "phonk", "गाना", "म्यूजिक")
        // Named game trigger like "chess khelo", "ludo khel do", "sudoku khelo" checked FIRST!
        if (!isMakeGame && !isStopGame && !isMusicPlay && !hasSub("youtube", "video", "reel")) {
            Regex("^([\\p{L}][\\p{L}0-9 ]{1,18}?)\\s+(?:ko\\s+|mein\\s+|me\\s+)?(?:khelo|khel\\s+do|khel\\s+de|khel\\s+kar\\s+dikhao|खेलो)$", RegexOption.IGNORE_CASE)
                .find(normRaw.trim())?.let { m ->
                    val appCandidate = m.groupValues[1].trim()
                    val cLow = appCandidate.lowercase(Locale.ROOT)
                    val genericWords = setOf(
                        "game", "ye", "is", "yah", "koi", "ek", "bhai", "tum", "khud", "mera", "mere",
                        "ye game", "is game", "yah game", "koi game", "ek game", "bhai game", "bhai ek game", "mere liye", "humare liye"
                    )
                    if (cLow in genericWords || cLow.endsWith(" game")) {
                        return res(act("streak_play").put("apps", "current"), say = "")
                    } else if (appCandidate.length >= 3) {
                        return res(act("streak_play").put("apps", appCandidate), say = "")
                    }
                }
        }
        val wantsGenericPlay = !isMakeGame && !isStopGame && !isMusicPlay && (
            hasSub(
                "game khelo", "ye game", "is game", "yah game", "play this game", "play game", "play a game",
                "auto play", "autoplay", "khel kar dikhao", "game khel", "khel de", "khel do", "khelde", "kheldo",
                "khel sakte", "khel sakti", "kheloge", "kheliye", "khud khelo", "khud khel",
                "streak puri", "strike puri", "daily streak", "daily strike", "streak poori",
                "गेम खेलो", "इस गेम को खेलो", "ये गेम खेलो", "गेम खेल", "स्ट्रीक पूरी", "खेल दो", "खेल दे"
            )
        )
        if (wantsGenericPlay) {
            return res(act("streak_play").put("apps", "current"), say = "")
        }

        // 4c2. Antigravity Agent Console, v3.0 Dashboards & Pocket Tools
        if (hasSub("memory dashboard", "memory manager", "meri memory", "chat history search", "मेमोरी डैशबोर्ड")) {
            return res(act("memory_dashboard"), say = "")
        }
        if (hasSub("privacy dashboard", "security audit", "permission scan", "permission audit", "security dashboard", "सिक्योरिटी ऑडिट", "प्राइवेसी डैशबोर्ड")) {
            return res(act("privacy_security"), say = "")
        }
        if (hasSub("agent console", "antigravity", "tool hub", "agent mode", "agent tools", "tools kholo", "टूल बॉक्स", "एजेंट")) {
            return res(act("agent_console"), say = "")
        }
        if (hasSub("preview dikhao", "app preview", "html preview", "html chalao", "index.html chalao", "प्रीव्यू दिखाओ", "ऐप चलाओ")) {
            val fileM = Regex("([\\w.-]+\\.html?)", RegexOption.IGNORE_CASE).find(raw)
            return res(act("preview_html").put("file", fileM?.groupValues?.get(1).orEmpty()), say = "")
        }
        Regex("^(?:agent\\s+se|autonomous\\s+mode|autonomous|khud\\s+plan\\s+karke|khud\\s+se|एजेंट\\s+से)\\s+(.+?)(?:\\s+(?:karwao|karo|karao|banao|bana\\s*do|करवाओ|करो|बनाओ))?$", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val goal = m.groupValues[1].trim()
                if (goal.length >= 3) return res(act("agent_run").put("goal", goal), say = "")
            }
        Regex("^(?:web\\s+research|research|google\\s+research|deep\\s+search|रिसर्च)(?:\\s+karo|\\s+about|\\s+on)?\\s+(.+)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val q = m.groupValues[1].trim()
                if (q.length >= 2) return res(act("web_research").put("query", q), say = "")
            }
        Regex("^(?:url\\s+padho|read\\s+url|fetch\\s+url|page\\s+padho|site\\s+padho)\\s+(\\S+)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                return res(act("read_url").put("url", m.groupValues[1].trim()), say = "")
            }
        if (hasSub("files dikhao", "workspace files", "file list", "ws ls", "फाइल दिखाओ")) {
            return res(act("ws_list"), say = "")
        }
        Regex("^(?:file\\s+banao|create\\s+file|write\\s+file)\\s+(\\S+)(?:\\s+(.+))?$", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val path = m.groupValues[1].trim()
                val content = m.groupValues[2].trim()
                return res(act("ws_write").put("path", path).put("content", content), say = "")
            }
        Regex("^(?:code\\s+search|grep|file\\s+search)\\s+(.+)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val q = m.groupValues[1].trim()
                if (q.isNotBlank()) return res(act("ws_grep").put("query", q), say = "")
            }
        Regex("^(?:terminal|cmd|run\\s+cmd)\\s+(.+)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val cmd = m.groupValues[1].trim()
                if (cmd.isNotBlank()) return res(act("safe_cmd").put("cmd", cmd), say = "")
            }
        Regex("^(?:plan\\s+banao|make\\s+plan|create\\s+plan|checklist\\s+banao|प्लान\\s+बनाओ)\\s+(.+)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val goal = m.groupValues[1].trim()
                if (goal.length >= 2) return res(act("plan_goal").put("goal", goal), say = "")
            }

        // 4d. v2.9.8 Voice Studio, Presets, Pitch, Bluetooth Mic, Plugin Store, Creator Studio (Voice/Video), VIP Contacts & Ask-Once
        if (hasSub("voice studio", "awaaz studio", "awaj studio", "awaaz setting", "awaj setting", "voice setting", "आवाज़ सेटिंग")) {
            return res(act("voice_studio"), say = "")
        }
        if (hasSub("bluetooth mic", "bt mic", "earphone mic", "headset mic", "ब्लूटूथ माइक")) {
            val on = !hasWord("off", "band", "disable", "बंद")
            return res(act("bt_mic").put("enabled", on), say = "")
        }
        if (hasSub("pitch badhao", "awaaz patli", "awaj patli", "higher pitch")) {
            return res(act("voice_pitch").put("delta", 0.08), say = "")
        }
        if (hasSub("pitch kam", "awaaz bhari", "awaj bhari", "lower pitch", "deep voice")) {
            return res(act("voice_pitch").put("delta", -0.08), say = "")
        }
        VoicePresets.findPresetFromSpeech(t)?.let { preset ->
            if (hasWord("voice", "awaaz", "awaj", "tone", "sound", "karo", "lagao", "set", "आवाज़", "करो")) {
                return res(act("voice_preset").put("id", preset.id), say = "")
            }
        }
        if (hasSub("plugin store", "plugins dikhao", "plugin add", "plugin kholo", "mere plugin", "all plugins", "प्लगइन")) {
            return res(act("plugin_store"), say = "")
        }
        if (hasSub("ek baar pooch", "poochkar bhejo", "pooch kar bhejo", "poochkar message", "pooch kar message", "ask before send", "confirm before send")) {
            return res(act("self_setting").put("key", "direct_send").put("value", "false"), say = "")
        }
        // VIP Important People Contacts
        if (hasSub("vip list", "vip dikhao", "vip contacts", "jaruri log", "zaroori log", "vip kaun")) {
            return res(act("vip_list"), say = "")
        }
        Regex("([\\p{L}][\\p{L}\\s]{1,20}?)\\s+ko\\s+vip\\s+(?:mein\\s+|me\\s+|mai\\s+)?(?:add|jodo|daalo|dal|rakh|save)(?:\\s+(?:karo|kar|do))?", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val nm = m.groupValues[1].trim()
                if (nm.length >= 2) return res(act("vip_add").put("name", nm), say = "")
            }
        Regex("vip\\s+(?:mein\\s+|add\\s+)?([\\p{L}][\\p{L}\\s]{1,20})$", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val nm = m.groupValues[1].trim()
                if (nm.length >= 2 && !nm.lowercase(Locale.ROOT).contains("list") && !nm.lowercase(Locale.ROOT).contains("dikhao") && !nm.lowercase(Locale.ROOT).contains("hatao")) {
                    return res(act("vip_add").put("name", nm), say = "")
                }
            }
        Regex("([\\p{L}][\\p{L}\\s]{1,20}?)\\s+ko\\s+vip\\s+(?:se\\s+)?(?:hatao|remove|delete|nikalo)(?:\\s+karo)?", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val nm = m.groupValues[1].trim()
                if (nm.length >= 2) return res(act("vip_remove").put("name", nm), say = "")
            }
        // SocialPilot: Instagram Reels / YouTube Shorts auto-scroll & Gallery -> Reel/Short handoff (BEFORE offline MP4 generator!)
        if (hasSub(
                "scroll band", "scroll ruko", "scroll rok", "auto scroll stop", "stop scroll",
                "reels band", "reels ruko", "shorts band", "shorts ruko", "स्क्रॉल बंद", "स्क्रॉल रोको"
            )) {
            return res(act("reel_scroll_stop"), say = "")
        }
        val mentionsSocial = hasWord("instagram", "insta", "instragram", "youtube", "yt", "इंस्टाग्राम", "यूट्यूब")
        val mentionsReelOrShort = hasWord("reel", "reels", "short", "shorts", "रील", "रील्स", "शॉर्ट", "शॉर्ट्स")
        val mentionsGallery = hasSub("gallery", "galery", "galry", "gellery", "camera roll", "गैलरी")
        val mentionsUploadOrPost = hasWord("upload", "post", "share", "daalo", "dalo", "lagao", "banao", "bana", "बनाओ", "डालो", "अपलोड", "पोस्ट", "शेयर")
        if ((mentionsGallery && (mentionsSocial || mentionsReelOrShort || hasWord("video", "वीडियो"))) ||
            (mentionsSocial && mentionsReelOrShort && mentionsUploadOrPost && !hasWord("scroll", "स्क्रॉल", "chalao", "चलाओ"))) {
            val target = if (hasWord("youtube", "yt", "यूट्यूब") || (!hasWord("instagram", "insta", "instragram", "इंस्टाग्राम") && hasWord("short", "shorts", "शॉर्ट", "शॉर्ट्स"))) "youtube" else "instagram"
            val autoLatest = hasSub("latest", "last", "aakhiri", "akhiri", "naya", "लेटेस्ट", "आखिरी", "नया")
            return res(act("share_video_to_app").put("target", target).put("auto_latest", autoLatest), say = "")
        }
        val mentionsScrollVerb = hasSub("scroll", "chalao", "chala", "swipe", "auto", "स्क्रॉल", "चलाओ", "स्वाइप")
        val isSingleReelMove = hasSub("next reel", "agli reel", "agla reel", "next short", "agla short", "agli short", "ek scroll", "ek baar", "अगली रील", "अगला शॉर्ट")
        val isReelQuestion = hasWord("kya", "kaise", "kyun", "what", "how", "why", "क्या", "कैसे", "क्यों") && !hasSub("scroll", "स्क्रॉल", "chalao", "चलाओ")
        if (!isReelQuestion && ((mentionsReelOrShort && (mentionsScrollVerb || isSingleReelMove)) ||
            (mentionsSocial && hasSub("scroll", "स्क्रॉल", "auto scroll")))) {
            val app = when {
                hasWord("youtube", "yt", "यूट्यूब") -> "youtube"
                hasWord("instagram", "insta", "instragram", "इंस्टाग्राम") -> "instagram"
                hasWord("short", "shorts", "शॉर्ट", "शॉर्ट्स") -> "youtube"
                hasWord("reel", "reels", "रील", "रील्स") -> "instagram"
                else -> "current"
            }
            val dir = if (hasWord("previous", "prev", "pichli", "pichla", "upar", "ऊपर", "पिछली", "पिछला")) "up" else "down"
            val intM = Regex("(?:har|every)\\s*(\\d{1,2})\\s*(?:sec|second|s|सेकंड)", RegexOption.IGNORE_CASE).find(raw)
            val intervalSec = intM?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(3, 30) ?: 5
            return res(
                act("reel_scroll")
                    .put("app", app)
                    .put("dir", dir)
                    .put("interval_sec", intervalSec)
                    .put("single", isSingleReelMove && !hasSub("auto", "lagatar", "लगातार")),
                say = ""
            )
        }
        // Creator Studio: Prompt -> Voice (.wav), Video (.mp4), or hub
        if (hasSub("creator studio", "media studio", "studio kholo")) {
            return res(act("creator_studio").put("tab", 0), say = "")
        }
        Regex("(?:voice|audio|awaaz|awaj|आवाज़|ऑडियो)\\s+(?:banao|bana\\s*do|create|generate)(?:\\s+(?:karo|kar|do))?\\s*[:\\-]?\\s*(.*)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val prompt = m.groupValues[1].trim()
                return res(act("creator_studio").put("tab", 0).put("prompt", prompt).put("auto_run", prompt.isNotBlank()), say = "")
            }
        Regex("(?:video|reel|short|वीडियो|रील)\\s+(?:banao|bana\\s*do|create|generate)(?:\\s+(?:karo|kar|do))?\\s*[:\\-]?\\s*(.*)", RegexOption.IGNORE_CASE)
            .find(raw.trim())?.let { m ->
                val prompt = m.groupValues[1].trim()
                return res(act("creator_studio").put("tab", 1).put("prompt", prompt).put("auto_run", prompt.isNotBlank()), say = "")
            }

        // 5. Offline personal memory: user name & notes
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

        // 2b. Self-adaptation & Custom Rules ("jab main gym kahun to volume 90 karo", "ab se Hindi mein bolo", "bina pooche message bhejo")
        parseSelfCommand(t, normRaw, wordSet)?.let { return res(it, say = "") }

        // 2c. Active AI Chat reply ("reply web html game", "jawab do yes build it")
        val replyM = Regex("^(?:reply|jawab\\s+do|jawab|ismein\\s+likho|chat\\s+mein\\s+likho|wahan\\s+likho|जवाब\\s+दो|रिप्लाई)\\s*[:\\-]?\\s*(.+)", RegexOption.IGNORE_CASE).find(raw.trim())
        if (replyM != null) {
            val ans = replyM.groupValues[1].trim()
            if (ans.isNotBlank()) return res(act("ai_reply").put("text", ans), say = "")
        }
        val mentionsAiApp = hasSub("claude", "clod", "claud", "chatgpt", "gemini", "क्लाउड", "क्लॉड", "चैटजीपीटी", "जेमिनी")
        if (!mentionsAiApp && hasSub("jo poocha", "jo pucha", "jo puche", "is chat par dhyan", "chat par dhyan", "is app par dhyan", "जो पूछा", "इस चैट पर ध्यान")) {
            return res(act("watch_current").put("hint", raw.trim()), say = "")
        }

        // 6. Fast SMART Messaging parser (handles with body AND without body like "bhai Ravi ko message karo"!)
        val hasTimeHint = hasWord("kal", "कल", "parso", "परसों", "baad", "बाद", "baje", "बजे", "roz", "रोज", "daily")
        if (!hasTimeHint) {
            parseImmediateMessage(raw, ws, hasWord("sms", "एसएमएस"), hasSub("whatsapp", "whatsup", "watsapp", "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सऐप", "व्हाट्सअप"), defaultMsgChannel, hi, nowMs)?.let { return it }
        }

        // 6b. Battery charge alert ("80 percent charge ho jaye to batana", "charge alert 85", "charge alert band karo")
        if ((hasWord("charge", "charging", "battery", "चार्ज", "चार्जिंग", "बैटरी")) &&
            (hasWord("alert", "batana", "bata", "bolna", "bol", "btao", "notify", "alarm", "अलर्ट", "बताना", "बोलना", "बोल", "हो जाए", "ho jaye", "ho jaaye") || hasSub("ho jaye", "ho jaaye", "pura charge", "full charge"))) {
            if (hasWord("off", "band", "disable", "बंद")) {
                return res(act("battery_alert").put("enabled", false), say = "")
            }
            val pct = digits.find(t)?.value?.toIntOrNull()?.coerceIn(50, 100) ?: if (hasWord("full", "pura", "पूरा", "फुल")) 100 else 80
            return res(act("battery_alert").put("enabled", true).put("percent", pct), say = "")
        }

        // 6c. Watchdog control ("dhyan band karo", "claude status", "watch band")
        if ((hasWord("watch", "dhyan", "monitor", "ध्यान", "मॉनिटर")) && hasWord("band", "stop", "off", "hato", "hatao", "बंद", "रोको")) {
            return res(act("watch_stop"), say = "")
        }
        if ((hasWord("watch", "dhyan", "monitor", "claude", "ध्यान") && hasWord("status", "haal", "progress", "kya hua", "स्टेटस", "क्या हुआ"))) {
            return res(act("watch_status"), say = "")
        }

        // 6d. Away Mode & Auto-DM ("away mode on", "main bahar ja raha hoon", "auto dm on/off", "auto reply log")
        if ((hasWord("away", "busy", "bahar", "बाहर", "बिजी", "अवे") && hasWord("mode", "on", "off", "chalu", "band", "ja", "sambhal", "dekh", "baat", "चालू", "बंद", "संभाल", "देख", "बात")) ||
            ((hasSub("auto dm", "auto-dm", "auto reply", "auto-reply", "ऑटो रिप्लाई", "ऑटो डीएम")) && hasWord("on", "off", "chalu", "band", "enable", "disable", "चालू", "बंद")) ||
            hasSub("main wapas aa gaya", "wapas aa gaya", "i am back", "kisi ka phone aaye")) {
            val turnOff = hasWord("off", "band", "disable", "wapas", "बंद", "वापस")
            return if (turnOff) {
                res(act("away_mode").put("enabled", false), say = "")
            } else {
                res(act("away_mode").put("enabled", true), say = "")
            }
        }
        if (hasSub("auto reply log", "dm log", "away log", "absence mein", "mere bina kya aaya", "किसका मैसेज आया", "ऑटो रिप्लाई लॉग")) {
            return res(act("away_log"), say = "")
        }

        // 6e. Offline Job Helper ("resume banao", "cover letter", "hr message", "interview prep", "naukri search ...")
        if (hasWord("resume", "cv", "biodata", "रिज्यूमे", "बायोडाटा")) {
            return res(act("job_resume"), say = "")
        }
        if (hasSub("cover letter", "कवर लेटर", "job application letter")) {
            return res(act("job_cover"), say = "")
        }
        if (hasSub("hr message", "hr email", "job message", "job dm", "recruiter message", "hr ko message")) {
            return res(act("job_hr_msg"), say = "")
        }
        if (hasSub("interview prep", "interview questions", "interview ki taiyari", "इंटरव्यू")) {
            return res(act("job_interview"), say = "")
        }
        if (hasWord("naukri", "linkedin", "indeed", "internshala", "नौकरी") &&
            hasWord("search", "find", "dhundo", "khojo", "job", "jobs", "सर्च", "ढूंढो", "जॉब")) {
            val q = rest(t, setOf("naukri", "linkedin", "indeed", "internshala", "job", "jobs", "नौकरी", "जॉब"))
            val portal = when {
                hasWord("linkedin") -> "linkedin"
                hasWord("indeed") -> "indeed"
                hasWord("internshala") -> "internshala"
                else -> "naukri"
            }
            return res(act("job_search").put("portal", portal).put("query", q.ifBlank { "developer" }), say = "")
        }

        // 6f. AI app handoff ("claude se app banana hai", "claude mein likho ...", "chatgpt se pucho ...")
        parseAiHandoff(t, raw, ws)?.let { return res(it, say = "") }

        // 6g. PC-style Offline File Desk & HTML/JS Sandbox
        if (hasSub("file desk", "code editor", "scratchpad", "html preview", "code sandbox", "file manager", "कोड एडिटर", "फाइल डेस्क")) {
            return res(act("file_desk"), say = "")
        }

        // 6g2. Dual-mode Image Studio & Nano Banana 2 AI Creator
        val wantsNanoBanana = hasSub("nano banana", "banana 2", "ai image", "ai photo", "realistic image", "realistic photo")
        if (wantsNanoBanana ||
            (hasWord("image", "photo", "poster", "logo", "wallpaper", "banner", "card", "इमेज", "फोटो", "पोस्टर", "लोगो", "वॉलपेपर") &&
                hasWord("banao", "bana", "create", "generate", "design", "draw", "studio", "बनाओ", "बना", "क्रिएट", "डिज़ाइन")) ||
            hasSub("image studio", "photo studio")) {
            val engine = if (wantsNanoBanana) "nano_banana" else "offline"
            val title = normRaw.trim().replace(
                Regex("(?:nano\\s+banana\\s*2?|banana\\s*2?|realistic|ai\\s+image|ai\\s+photo|image|photo|poster|logo|wallpaper|banner|card|studio|banao|bana|create|generate|design|draw|se|mein|jaise|jaisi|ek|meri|mere|mera|ka|ki|ke|for|of|with|please|इमेज|फोटो|पोस्टर|लोगो|वॉलपेपर|बनाओ|बना)", RegexOption.IGNORE_CASE),
                " "
            ).replace(Regex("\\s+"), " ").trim()
            return if (title.length >= 2 && !hasSub("image studio", "photo studio")) {
                res(
                    act("generate_image")
                        .put("prompt", title)
                        .put("engine", engine)
                        .put("kind", when {
                            hasWord("wallpaper", "वॉलपेपर") -> "wallpaper"
                            hasWord("banner") -> "banner"
                            hasWord("logo", "लोगो") -> "logo"
                            else -> "poster"
                        }),
                    say = ""
                )
            } else {
                res(act("image_studio").put("prompt", title).put("engine", engine), say = "")
            }
        }

        // 6h. PC-style Multi-Step Routines ("morning routine", "study mode", "night mode", "routine gym", "routines dikhao")
        if ((hasWord("routine", "routines", "workflow", "macro", "रूटीन") && hasWord("list", "dikhao", "show", "batao", "दिखाओ", "बताओ"))) {
            return res(act("list_routines"), say = "")
        }
        when {
            hasSub("morning routine", "subah ka routine", "morning brief", "good morning routine") ->
                return res(act("run_routine").put("name", "morning"), say = "")
            hasSub("study mode", "work mode", "focus mode", "padhai mode", "पढ़ाई मोड", "फोकस मोड") ->
                return res(act("run_routine").put("name", "study"), say = "")
            hasSub("night mode", "sleep mode", "sone ja raha", "सोने जा रहा") ->
                return res(act("run_routine").put("name", "night"), say = "")
            hasSub("coding mode", "dev mode", "code mode") ->
                return res(act("run_routine").put("name", "coding"), say = "")
            hasWord("routine", "workflow", "macro", "रूटीन") -> {
                val nm = rest(t, setOf("routine", "workflow", "macro", "रूटीन", "chalao", "run", "start"))
                if (nm.isNotBlank()) return res(act("run_routine").put("name", nm), say = "")
            }
        }

        // 6i. Human pronoun follow-ups ("usko call karo", "wahi message sms par bhejo", "thoda aur badhao", "wahi app kholo")
        if (hasWord("usko", "use", "unhe", "unhen", "him", "her", "उसको", "उसे") && ContextTracker.lastContact.isNotBlank()) {
            val tgt = ContextTracker.lastContact
            if (hasWord("call", "dial", "phone", "कॉल", "फोन")) {
                return res(act("call").put("target", tgt).put("speaker", true))
            }
            if ((hasWord("wahi", "same", "dubara", "fir", "phir", "वही", "दोबारा") || hasSub("bhi bhejo")) && ContextTracker.lastMessageText.isNotBlank()) {
                val ch = when {
                    hasWord("sms", "एसएमएस") -> "sms"
                    hasSub("whatsapp", "व्हाट्सएप", "व्हाट्सऐप") -> "whatsapp"
                    else -> ContextTracker.lastMessageChannel
                }
                return res(act(ch).put("target", tgt).put("text", ContextTracker.lastMessageText), say = "")
            }
            if (hasWord("message", "msg", "whatsapp", "sms", "मैसेज", "व्हाट्सएप")) {
                val ch = if (hasWord("sms", "एसएमएस")) "sms" else "whatsapp"
                Pending.draft = MsgDraft(target = tgt, channel = ch, at = nowMs)
                val chLabel = if (ch == "whatsapp") "WhatsApp" else "SMS"
                val disp = tgt.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
                return JSONObject()
                    .put("say", if (hi) "$disp को $chLabel पर क्या भेजूँ?" else "$disp ko $chLabel par kya bhejun?")
                    .put("local", true).put("draft_prompt", true).put("draft_target", disp).put("draft_channel", ch)
            }
        }
        if (hasSub("wahi message", "same message") && ContextTracker.lastContact.isNotBlank() && ContextTracker.lastMessageText.isNotBlank()) {
            val ch = if (hasWord("sms", "एसएमएस")) "sms" else "whatsapp"
            return res(act(ch).put("target", ContextTracker.lastContact).put("text", ContextTracker.lastMessageText), say = "")
        }
        if (hasWord("thoda", "aur", "थोड़ा", "और") && !hasWord("torch", "alarm", "timer", "note", "task")) {
            val d = digits.find(t)?.value?.toIntOrNull()?.coerceIn(5, 50) ?: 15
            if (hasWord("badhao", "badha", "zyada", "upar", "up", "louder", "बढ़ाओ", "बढ़ा", "ज्यादा")) {
                return res(act("volume_delta").put("delta", d), say = "")
            }
            if (hasWord("kam", "ghatao", "ghata", "dheere", "neeche", "lower", "कम", "घटाओ", "घटा", "धीरे")) {
                return res(act("volume_delta").put("delta", -d), say = "")
            }
        }
        if ((hasSub("wahi app", "last app", "dubara kholo")) && ContextTracker.lastApp.isNotBlank()) {
            return res(act("open_app").put("name", ContextTracker.lastApp))
        }

        // 7. Torch / flashlight
        if (hasWord("torch", "flashlight", "flash", "tarch", "टॉर्च", "टार्च", "फ्लैश")) {
            val off = hasWord("off", "band", "बंद", "बन्द", "bujha", "बुझा")
            return res(act("torch").put("on", !off))
        }

        // 8. Volume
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

        // 9. Timer
        if (hasWord("timer", "टाइमर")) {
            val n = digits.find(t)?.value?.toIntOrNull() ?: return null
            val sec = if (hasSub("second", "sec", "सेकंड")) n else if (hasSub("ghant", "hour", "घंट")) n * 3600 else n * 60
            return res(act("timer").put("seconds", sec))
        }

        // 10. Alarm
        if (hasWord("alarm", "अलार्म")) {
            val m = Regex("([0-9]{1,2})(?:[:.]([0-9]{2}))?").find(t) ?: return null
            var h = m.groupValues[1].toInt()
            val mi = m.groupValues[2].toIntOrNull() ?: 0
            if (hasWord("pm", "shaam", "sham", "raat", "rat", "dopahar", "शाम", "रात", "दोपहर") && h < 12) h += 12
            if (hasWord("am", "subah", "सुबह") && h == 12) h = 0
            return res(act("alarm").put("hour", h % 24).put("minute", mi.coerceIn(0, 59)))
        }

        // 11. Device info / status
        if (hasWord("ram", "storage", "memory", "space", "phone info", "device info", "device status", "system info", "स्टोरेज", "रैम", "मेमोरी")) {
            return res(act("device_info"), say = "")
        }

        // 12. Battery, time, date
        if (hasWord("battery", "charging", "बैटरी")) return res(act("battery"), say = "")
        if (hasSub("kitne baje", "कितने बजे", "time kya", "what time", "टाइम क्या") || t == "time" || t == "samay" || t == "समय") {
            return res(act("time"), say = "")
        }
        if (hasSub("tarikh", "तारीख", "date kya", "aaj kya din", "आज क्या दिन", "today date", "what date") || t == "date") {
            return res(act("date"), say = "")
        }

        // 13. Accessibility guided screen agent (with safety guard inside Actions/JarvisAccessibility)
        if (hasSub("screenshot", "स्क्रीनशॉट", "स्क्रीन शॉट")) return res(act("screenshot"))
        if (hasSub("lock kar", "लॉक कर", "screen lock", "स्क्रीन लॉक", "phone lock")) return res(act("lock"))
        if (hasSub(
                "screen padh", "read screen", "screen par kya", "kya dikh raha",
                "screen par sawal", "sawal jawab", "sawal ka jawab", "is sawal ka jawab",
                "iska jawab", "screen solve", "mcq solve", "answer this", "explain screen",
                "स्क्रीन पढ़", "स्क्रीन पढ", "स्क्रीन पर क्या", "सवाल जवाब", "सवाल का जवाब"
            ) || (hasWord("screen", "स्क्रीन") && hasWord("jawab", "answer", "solve", "explain", "जवाब"))) {
            val tapIt = hasSub("tap", "daba", "click", "select", "दबा", "क्लिक")
            return res(act("screen_qa").put("question", raw.trim()).put("tap_answer", tapIt), say = "")
        }
        val isGeneralQ = hasWord("kya", "kaise", "kyun", "kaisa", "kaisi", "what", "how", "why", "explain", "batao", "matlab", "क्या", "कैसे", "क्यों", "मतलब")
        if (!isGeneralQ && hasWord("scroll", "स्क्रॉल")) return res(act("scroll").put("dir", if (hasWord("up", "upar", "ऊपर")) "up" else "down"))
        if (!isGeneralQ && hasWord("tap", "click", "dabao", "press", "क्लिक", "टैप", "दबाओ")) {
            val q = rest(t, setOf("tap", "click", "dabao", "press", "button", "क्लिक", "टैप", "दबाओ", "बटन"))
            if (q.isNotBlank()) return res(act("click").put("text", q))
        }
        val typeM = Regex("^(?:type\\s+karo|type|yahan\\s+likho|likh\\s+do|likho|टाइप\\s+करो|टाइप|यहाँ\\s+लिखो|लिखो)\\s+(.+)", RegexOption.IGNORE_CASE).find(raw.trim())
        if (typeM != null && !hasSub("whatsapp", "note", "notes", "message", "sms", "claude", "chatgpt")) {
            val txt = typeM.groupValues[1].trim()
            if (txt.isNotBlank()) return res(act("type").put("text", txt))
        }

        // 14. Call answer / end
        val callW = hasWord("call", "कॉल", "phone", "फोन")
        if (callW && hasWord("uthao", "utha", "receive", "answer", "उठाओ", "उठा", "रिसीव")) return res(act("answer_call"))
        if (callW && hasWord("kaato", "kaat", "reject", "disconnect", "end", "काटो", "काट")) return res(act("end_call"))

        // 14b. Smart Music Playback (Spotify / YT Music / JioSaavn — searches & plays instead of blind media key!)
        parsePlayMusic(t, raw, ws, wordSet)?.let { return res(it, say = "") }

        // 15. Music / media control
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

        // 16. YouTube (skip pure informational questions like "youtube se paise kaise kamaye")
        val openWd = hasWord("open", "kholo", "khol", "खोलो", "खोल", "ओपन", "launch")
        val searchW = hasWord("search", "सर्च", "dhundo", "dhoondo", "ढूंढो", "ढूँढो", "khojo", "खोजो")
        if (t.contains("youtube") && (!isGeneralQ || openWd || searchW || hasWord("play", "chalao", "dikhao", "चलाओ", "दिखाओ"))) {
            val q = rest(t, setOf("youtube", "gaana", "गाना"))
            return if (q.isNotBlank()) res(act("youtube_search").put("query", q)) else res(act("open_app").put("name", "youtube"))
        }

        // 17. Navigation
        if (hasWord("navigate", "नेविगेट", "raasta", "रास्ता", "directions", "route") || hasSub("kaise jaun", "कैसे जाऊं")) {
            val q = rest(t, setOf("navigate", "नेविगेट", "raasta", "रास्ता", "directions", "route", "kaise", "jaun", "जाऊं", "जाऊँ", "कैसे", "batao", "बताओ", "bata", "बता"))
            if (q.isNotBlank()) return res(act("navigate").put("place", q))
        }

        // 18. Web search
        if (searchW || (hasWord("google", "गूगल") && !openWd)) {
            val q = rest(t, setOf("google", "गूगल"))
            if (q.isNotBlank()) return res(act("web_search").put("query", q))
        }

        // 19. Settings shortcuts (require explicit action verb or short non-question phrase)
        val hasSettingsIntent = openWd || hasWord("setting", "settings", "on", "off", "chalu", "band", "enable", "disable", "सेटिंग", "चालू", "बंद") ||
            (ws.size <= 3 && !isGeneralQ && !hasWord("slow", "problem", "password", "issue"))
        if (hasSettingsIntent) {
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
        }

        // 20. Short direct call ("Ravi ko call", "9876543210 dial" — never trigger on "phone lena hai" or "call center job")
        val phoneNotCall = hasWord("lena", "kharidna", "price", "rate", "center", "centre", "job", "battery", "camera", "screen", "kya", "kaise", "kyun", "number", "लेना", "खरीदना", "सेंटर", "जॉब", "क्या", "कैसे")
        val explicitCallVerb = hasWord("call", "dial", "कॉल") || (hasWord("phone", "फोन") && hasWord("karo", "lagao", "mila", "milao", "do", "करो", "लगाओ", "मिलाओ"))
        if (explicitCallVerb && !phoneNotCall && !hasTimeHint) {
            val d = t.filter { it.isDigit() || it == '+' }
            val target = if (d.count { it.isDigit() } >= 5) d else rest(t)
            if (target.isBlank() || target.split(' ').size > 3) return null
            return res(act("call").put("target", target).put("speaker", true))
        }

        // 21. Navigation global actions
        if (hasWord("notification", "notifications", "नोटिफिकेशन")) return res(act("notifications"))
        if (hasWord("recent", "recents", "रिसेंट")) return res(act("recents"))
        if (t == "home" || hasSub("home screen", "होम स्क्रीन") || t == "होम") return res(act("home"))
        if (hasWord("back", "wapas", "peeche", "वापस", "पीछे") && ws.size <= 3) return res(act("back"))

        // 22. Open app (skip generic conversational fillers like "kuch naya chalao")
        if (hasWord("open", "kholo", "khol", "खोलो", "खोल", "ओपन", "chalu", "चालू", "launch", "chalao", "चलाओ") && !isGeneralQ) {
            val nm = rest(t)
            val badAppWords = setOf("kuch", "naya", "purana", "sab", "ye", "wo", "woh", "baat", "aaj", "kal")
            val nmTokens = words(nm)
            if (nm.isNotBlank() && nmTokens.size <= 3 && nmTokens.none { it in badAppWords } &&
                !hasWord("python", "kotlin", "java", "javascript", "git", "linux")) {
                return res(act("open_app").put("name", nm))
            }
        }

        // 23. Safe offline calculator & unit conversion
        OfflineMath.tryEvaluate(raw, lang)?.let { (say, det) ->
            return reply(say, det)
        }

        // 24. Built-in offline knowledge, tutor, help, safety refusal & everyday chat
        OfflineKnowledge.answer(raw, lang, userName)?.let { (say, det) ->
            return reply(say, det)
        }

        return null
    }

    private fun parseAiHandoff(t: String, raw: String, ws: List<String>): JSONObject? {
        val aiApps = listOf(
            Triple("claude", "Claude", setOf("claude", "clod", "claud", "क्लाउड", "क्लॉड")),
            Triple("chatgpt", "ChatGPT", setOf("chatgpt", "gpt", "चैटजीपीटी")),
            Triple("gemini", "Gemini", setOf("gemini", "जेमिनी"))
        )
        val matched = aiApps.firstOrNull { (_, _, aliases) ->
            aliases.any { a -> a in ws || t.contains(a) }
        } ?: return null

        val hasHandoffCue = ws.any {
            it in setOf(
                "se", "से", "mein", "me", "में", "banao", "banana", "banwao", "banaye", "banani",
                "बनाना", "बनाओ", "बनवाओ", "likho", "लिखो", "type", "pucho", "poocho", "पूछो",
                "dhyan", "watch", "monitor", "ध्यान", "open", "khol", "kholo", "खोलो", "prompt", "bolo", "बोलो"
            )
        }
        if (!hasHandoffCue) return null

        val appName = matched.second
        val lowerRaw = raw.trim()
        // Extract prompt cleanly if user specified what to ask/build
        val skipOnlyOpen = ws.size <= 3 && ws.any { it in setOf("open", "kholo", "khol", "खोलो", "खोल") } &&
            !ws.any { it in setOf("banao", "banana", "banwao", "likho", "type", "pucho", "dhyan", "watch", "monitor", "prompt") }
        if (skipOnlyOpen) return null // let normal open_app handle "claude kholo"

        val prompt = Regex(
            "(?:claude|clod|claud|chatgpt|gpt|gemini|क्लाउड|क्लॉड|चैटजीपीटी|जेमिनी)\\s+(?:se|से|mein|me|में|par|pe|पर|open\\s+kar(?:ke)?|khol(?:kar|ke)?)?\\s*(?:bolo|likho|type\\s+karo|type|pucho|poocho|ki|कि|ye|यह)?\\s*(.+)",
            RegexOption.IGNORE_CASE
        ).find(lowerRaw)?.groupValues?.get(1)?.trim()
            ?.replace(Regex("\\s*(?:aur|and|ओर|और)?\\s*(?:uska|iska|unke)?\\s*(?:pura|poora|full)?\\s*(?:dhyan|dhyaan|watch|monitor|ध्यान).*$", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("\\s*(?:aur|and|और)?\\s*(?:jo\\s+poo?cha|jo\\s+puche|जो\\s+पूछा).*$", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?: ""

        return JSONObject()
            .put("type", "ai_handoff")
            .put("app", appName)
            .put("prompt", prompt)
            .put("watch", true)
    }

    private fun parseSelfCommand(t: String, raw: String, wordSet: Set<String>): JSONObject? {
        fun has(vararg w: String) = w.any { x -> if (x.contains(' ')) t.contains(x) else x in wordSet }

        // Teach custom rule: "jab main <trigger> kahun to <action> karna" or "seekho: <trigger> matlab <action>"
        val teachM = Regex("(?:jab\\s+main|whenever\\s+i\\s+say|जब\\s+मैं)\\s+(.+?)\\s+(?:kahun|kahu|bolun|bolu|say|कहूँ|बोलूँ)\\s+(?:to|toh|then|तो)\\s+(.+)", RegexOption.IGNORE_CASE).find(raw.trim())
            ?: Regex("(?:seekho|sikho|learn\\s+rule|rule\\s+add|सीखो)\\s*[:\\-]?\\s*(.+?)\\s+(?:matlab|means|=|->|मतलब)\\s+(.+)", RegexOption.IGNORE_CASE).find(raw.trim())
        if (teachM != null) {
            val trig = teachM.groupValues[1].trim().trim('"', '\'')
            val act = teachM.groupValues[2].trim().replace(Regex("\\s*(?:karna|kardo|karo|करना|करो)$", RegexOption.IGNORE_CASE), "").trim()
            if (trig.isNotBlank() && act.isNotBlank()) {
                return JSONObject().put("type", "learn_rule").put("trigger", trig).put("action", act)
            }
        }

        if ((has("rule", "rules", "config", "नियम", "रूल्स")) && has("dikhao", "show", "list", "batao", "दिखाओ", "बताओ")) {
            return JSONObject().put("type", "list_rules")
        }
        if ((has("rule", "rules", "नियम")) && has("delete", "hatao", "clear", "reset", "हटाओ", "रीसेट")) {
            val idx = Regex("[0-9]+").find(t)?.value?.toIntOrNull()
            return if (idx != null && !has("all", "sab", "saare")) JSONObject().put("type", "delete_rule").put("index", idx)
            else JSONObject().put("type", "clear_rules")
        }

        // Direct self-setting changes ("ab se Hindi mein bolo", "bina pooche message bhejo", "ab se mujhe boss kaho")
        val nickM = Regex("(?:ab\\s+se\\s+)?(?:mujhe|call\\s+me|मुझे)\\s+([\\p{L} ]{2,24}?)\\s+(?:kaho|kahna|bolo|bolna|bulao|कहो|बोलो|बुलाओ)", RegexOption.IGNORE_CASE).find(raw.trim())
        if (nickM != null) {
            val nick = nickM.groupValues[1].trim()
            val nickLow = nick.lowercase(Locale.ROOT)
            val blockedNick = setOf("ye", "hindi", "english", "hinglish", "mein", "me", "tez", "fast", "dheere", "slow", "bina", "normal", "sms", "whatsapp")
            if (nick.isNotBlank() && nickLow.split(Regex("\\s+")).none { it in blockedNick }) {
                return JSONObject().put("type", "self_setting").put("key", "nickname").put("value", nick)
            }
        }

        if (has("bina pooche", "direct send", "sidha bhejo", "seedha bhejo", "auto confirm", "बिना पूछे")) {
            return JSONObject().put("type", "self_setting").put("key", "direct_send").put("value", "true")
        }
        if (has("pehle puch", "puch kar bhej", "pooch kar bhej", "ask before send", "confirm on", "पूछ कर भेज")) {
            return JSONObject().put("type", "self_setting").put("key", "direct_send").put("value", "false")
        }

        if (has("ab se", "hamesha", "always", "setting", "badlo", "change", "अब से")) {
            when {
                has("hindi", "हिंदी") -> return JSONObject().put("type", "self_setting").put("key", "lang").put("value", "hi")
                has("english", "इंग्लिश") -> return JSONObject().put("type", "self_setting").put("key", "lang").put("value", "en")
                has("hinglish", "roman") -> return JSONObject().put("type", "self_setting").put("key", "lang").put("value", "hinglish")
                has("tez", "fast", "जल्दी", "तेज़") -> return JSONObject().put("type", "self_setting").put("key", "rate").put("value", "1.25")
                has("dheere", "slow", "धीरे") -> return JSONObject().put("type", "self_setting").put("key", "rate").put("value", "0.8")
                has("normal") -> return JSONObject().put("type", "self_setting").put("key", "rate").put("value", "1.0")
                has("sms", "एसएमएस") -> return JSONObject().put("type", "self_setting").put("key", "default_msg_channel").put("value", "sms")
                has("whatsapp", "व्हाट्सएप") -> return JSONObject().put("type", "self_setting").put("key", "default_msg_channel").put("value", "whatsapp")
                has("offline", "ऑफलाइन") -> return JSONObject().put("type", "self_setting").put("key", "brain_mode").put("value", "offline")
                has("online", "ऑनलाइन") -> return JSONObject().put("type", "self_setting").put("key", "brain_mode").put("value", "online")
                has("auto mode") -> return JSONObject().put("type", "self_setting").put("key", "brain_mode").put("value", "auto")
            }
        }
        return null
    }

    private fun parsePlayMusic(t: String, raw: String, ws: List<String>, wordSet: Set<String>): JSONObject? {
        val hasSpotify = "spotify" in wordSet || t.contains("स्पॉटिफाई") || t.contains("स्पॉटीफाई") || t.contains("spotyfy")
        val hasYtMusic = t.contains("youtube music") || t.contains("yt music")
        val hasSaavn = "jiosaavn" in wordSet || "saavn" in wordSet
        val hasSongWord = ws.any { it in setOf("song", "songs", "gaana", "gana", "music", "track", "playlist", "gaane", "गाना", "गाने", "म्यूजिक", "सॉन्ग") }
        val hasStrictPlayVerb = ws.any { it in setOf("play", "chalao", "chala", "bajao", "baja", "sunao", "suna", "चलाओ", "बजाओ", "सुनाओ", "प्ले") }
        val hasControlVerb = ws.any { it in setOf("roko", "rok", "pause", "stop", "band", "agla", "next", "pichla", "previous", "prev", "रोको", "बंद", "अगला", "पिछला") }

        if (hasControlVerb && !hasStrictPlayVerb) return null
        if (!hasSpotify && !hasYtMusic && !hasSaavn && !(hasSongWord && hasStrictPlayVerb && !t.contains("youtube"))) return null

        val musicNoise = fill + setOf(
            "spotify", "स्पॉटिफाई", "स्पॉटीफाई", "spotyfy", "youtube", "yt", "music", "म्यूजिक", "jiosaavn", "saavn",
            "song", "songs", "gaana", "gana", "gaane", "track", "गाना", "गाने", "सॉन्ग",
            "on", "off", "bajao", "baja", "बजाओ", "sunao", "suna", "सुनाओ", "प्ले", "karna", "karke", "please", "and", "aur"
        )
        val q = raw.trim().lowercase(Locale.ROOT).replace(punct, " ").split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in musicNoise }
            .joinToString(" ").trim()

        val app = when {
            hasSpotify -> "spotify"
            hasYtMusic -> "ytmusic"
            hasSaavn -> "saavn"
            else -> "spotify"
        }
        if (q.isBlank()) {
            return if (hasSpotify) JSONObject().put("type", "open_app").put("name", "Spotify")
            else if (hasYtMusic) JSONObject().put("type", "open_app").put("name", "YT Music")
            else if (hasSaavn) JSONObject().put("type", "open_app").put("name", "JioSaavn")
            else null
        }
        return JSONObject().put("type", "play_music").put("app", app).put("query", q)
    }

    private fun parseImmediateMessage(
        raw: String,
        ws: List<String>,
        isSmsExplicit: Boolean,
        isWaExplicit: Boolean,
        defaultChannel: String,
        hi: Boolean,
        nowMs: Long
    ): JSONObject? {
        val msgWords = setOf(
            "message", "msg", "massage", "massege", "masej", "meseg", "sandesh", "sms", "text",
            "whatsapp", "whatsup", "watsapp", "मैसेज", "मेसेज", "संदेश", "एसएमएस", "व्हाट्सएप", "व्हाट्सऐप", "वॉट्सऐप", "व्हाट्सअप"
        )
        val hasMsgCue = isWaExplicit || isSmsExplicit || ws.any { it in msgWords }
        if (!hasMsgCue) return null
        if (ws.any { it in setOf("open", "kholo", "khol", "खोलो", "खोल", "ओपन", "launch") } &&
            !ws.any { it in setOf("ko", "को", "ka", "का", "to", "bhejo", "भेजो", "send", "karo", "करो") }) {
            return null
        }

        val channel = when {
            isWaExplicit -> "whatsapp"
            isSmsExplicit -> "sms"
            else -> if (defaultChannel == "sms") "sms" else "whatsapp"
        }
        val chLabel = if (channel == "whatsapp") "WhatsApp" else "SMS"

        val verbs = setOf("bhejo", "bhej", "bhejna", "भेजो", "भेज", "भेजना", "likho", "लिखो", "send", "सेंड", "karo", "kar", "करो", "कर", "kardo", "करदो", "bolo", "बोलो")
        val skipLead = verbs + setOf("ki", "कि", "ke", "के", "that", "hai", "है", "bhai", "do", "दो", "dena", "देना", "please", "pls", "yaar")
        val rawClean = raw.trim().replace(Regex("(?<!\\d):|:(?!\\d)"), " ").replace(punct, " ")
        val rawWords = rawClean.split(Regex("\\s+")).filter { it.isNotBlank() }
        val cleanWs = rawWords.map { it.lowercase(Locale.ROOT) }

        // Pattern A: "[bhai] Ravi ko/ka [whatsapp/sms] [bhejo/send karo] [ki] <optional text>"
        val iKo = cleanWs.indexOfFirst { it == "ko" || it == "को" }.takeIf { it > 0 }
            ?: cleanWs.indexOfFirst { it == "ka" || it == "का" }.takeIf { it > 0 }
            ?: -1
        if (iKo > 0) {
            val target = cleanWs.subList(0, iKo).filter { it !in msgNoise }.joinToString(" ").trim()
            if (target.isNotBlank() && target.split(' ').size <= 3) {
                val afterKoWs = cleanWs.subList(iKo + 1, cleanWs.size)
                val relVerb = afterKoWs.indexOfFirst { it in verbs }
                val bodyStart = if (relVerb >= 0) iKo + 1 + relVerb + 1 else -1

                var text = ""
                if (bodyStart >= 0 && bodyStart < rawWords.size) {
                    var tw = rawWords.subList(bodyStart, rawWords.size)
                    // Drop ALL consecutive leading verbs/connectors (fixes "message send karo hello" -> "hello"!)
                    while (tw.isNotEmpty() && tw[0].lowercase(Locale.ROOT).trim(':', '-', '"', '\'') in skipLead) {
                        tw = tw.drop(1)
                    }
                    text = tw.joinToString(" ").trim()
                }
                // Fallback: look between iKo and relVerb (fixes "Ravi ko hello message send karo" -> "hello"!)
                if (text.isBlank() && relVerb > 0) {
                    val mid = afterKoWs.subList(0, relVerb).filter { it !in msgNoise }
                    if (mid.isNotEmpty()) text = mid.joinToString(" ").trim()
                } else if (text.isBlank() && relVerb < 0) {
                    val middle = afterKoWs.filter { it !in msgNoise }
                    if (middle.isNotEmpty()) text = middle.joinToString(" ").trim()
                }

                if (text.isNotBlank()) {
                    return JSONObject()
                        .put("say", "")
                        .put("actions", JSONArray().put(JSONObject().put("type", channel).put("target", target).put("text", text)))
                        .put("local", true)
                }

                // NO body spoken yet: INSTANTLY ask draft prompt instead of hanging!
                Pending.draft = MsgDraft(target = target, channel = channel, at = nowMs)
                val displayTarget = target.split(' ').joinToString(" ") { w ->
                    w.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
                }
                val ask = if (hi) "$displayTarget को $chLabel पर क्या मैसेज भेजूँ?" else "$displayTarget ko $chLabel par kya message bhejun?"
                return JSONObject()
                    .put("say", ask)
                    .put("local", true)
                    .put("draft_prompt", true)
                    .put("draft_target", displayTarget)
                    .put("draft_channel", channel)
            }
        }

        // Pattern C: "send message to Ravi <text>" / "whatsapp Ravi <text>" / "message Ravi"
        val iTo = ws.indexOfFirst { it == "to" }
        if (iTo >= 0 && iTo + 1 < ws.size) {
            val target = ws[iTo + 1].takeIf { it !in msgNoise } ?: ""
            if (target.isNotBlank()) {
                var body = if (iTo + 2 < rawWords.size) rawWords.subList(iTo + 2, rawWords.size) else emptyList()
                while (body.isNotEmpty() && body[0].lowercase(Locale.ROOT) in (skipLead + "saying")) body = body.drop(1)
                val text = body.joinToString(" ").trim()
                if (text.isNotBlank()) {
                    return JSONObject()
                        .put("say", "")
                        .put("actions", JSONArray().put(JSONObject().put("type", channel).put("target", target).put("text", text)))
                        .put("local", true)
                }
                Pending.draft = MsgDraft(target = target, channel = channel, at = nowMs)
                val displayTarget = target.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
                val ask = if (hi) "$displayTarget को $chLabel पर क्या मैसेज भेजूँ?" else "$displayTarget ko $chLabel par kya message bhejun?"
                return JSONObject()
                    .put("say", ask)
                    .put("local", true)
                    .put("draft_prompt", true)
                    .put("draft_target", displayTarget)
                    .put("draft_channel", channel)
            }
        }

        return null
    }

    private fun parseSchedule(t: String, ws: List<String>, raw: String, nowMs: Long, hi: Boolean): JSONObject? {
        val wordSet = ws.toSet()
        fun has(vararg w: String) = w.any { it in wordSet }

        val remindTrigger = has("yaad", "remember", "remind", "reminder", "याद", "रिमाइंड", "रिमाइंडर")
        val waW = t.contains("whatsapp") || t.contains("व्हाट्सएप") || t.contains("व्हाट्सऐप")
        val smsW = has("sms", "message", "msg", "मैसेज", "एसएमएस")
        val isPostRemind = has("instagram", "insta", "facebook", "fb", "reel", "post", "इंस्टाग्राम", "फेसबुक")
        val hasDuo = t.contains("duolingo")
        val hasMat = t.contains("matiks")
        val isStreakTask = hasDuo || hasMat
        val isSchedCue = has("baad", "बाद", "kal", "कल", "parso", "परसों", "roz", "रोज", "daily", "weekly", "har", "हर", "baje", "बजे", "at")

        if (!isSchedCue) return null
        if (!remindTrigger && !waW && !smsW && !isPostRemind && !isStreakTask) return null
        if (has("alarm", "अलार्म") && !remindTrigger && !isStreakTask) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        var repeat = ""
        var matchedTime = false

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

        if (isStreakTask && !waW && !smsW) {
            val apps = mutableListOf<String>()
            if (hasDuo) apps.add("duolingo")
            if (hasMat) apps.add("matiks")
            val label = apps.joinToString(" + ") { it.replaceFirstChar { ch -> ch.titlecase(Locale.ROOT) } }
            task.put("type", "streak_play")
                .put("apps", apps.joinToString(","))
                .put("box_title", "$label Daily Streak")
            if (repeat.isNotEmpty()) task.put("repeat", repeat)
            return JSONObject().put("type", "schedule").put("when", whenStr).put("task", task)
        }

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
