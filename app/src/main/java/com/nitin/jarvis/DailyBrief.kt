package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class BriefItemInfo(val category: String, val appLabel: String)

data class BriefEntry(
    val category: String, // "email" | "job"
    val appLabel: String,
    val pkg: String,
    val title: String,
    val body: String,
    val ts: Long,
    val seen: Boolean
)

// Local private inbox digest for Emails + Apna + WorkIndia + Naukri + Indeed + LinkedIn + Internshala.
// Captured directly from Android NotificationListenerService (zero cloud upload, zero passwords needed)
// and used to deliver warm human-like greetings when the user unlocks their phone.
object DailyBrief {
    private const val PREF = "sarvesh_daily_brief"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 60
    private const val DEDUP_WINDOW_MS = 2 * 3_600_000L

    private val EMAIL_PKGS = mapOf(
        "com.google.android.gm" to "Gmail",
        "com.microsoft.office.outlook" to "Outlook",
        "com.yahoo.mobile.client.android.mail" to "Yahoo Mail",
        "ch.protonmail.android" to "Proton Mail",
        "com.samsung.android.email.provider" to "Email",
        "com.zoho.mail" to "Zoho Mail",
        "me.bluemail.mail" to "BlueMail",
        "com.readdle.spark" to "Spark"
    )

    private val JOB_PKGS = mapOf(
        "com.apna" to "Apna",
        "com.apna.candidate" to "Apna",
        "in.workindia.nileshdungarwal.workindia" to "WorkIndia",
        "naukriApp.appModules.login" to "Naukri",
        "com.indeed.android.jobsearch" to "Indeed",
        "com.internshala.app" to "Internshala",
        "com.monsterindia.seeker.views" to "Foundit",
        "com.shine.mobile" to "Shine",
        "com.glassdoor.app" to "Glassdoor",
        "com.quikr.jobs" to "QuikrJobs"
    )

    private val JOB_TEXT_HINTS = listOf(
        "job", "hiring", "vacancy", "opening", "interview", "apply", "salary",
        "recruiter", "hr ", "role", "urgent hiring", "shortlisted", "walk-in", "work from home"
    )

    // Pure JVM-testable notification classifier
    fun classifyNotification(pkg: String, title: String, text: String): BriefItemInfo? {
        val pLow = pkg.lowercase(Locale.ROOT)
        val combined = "$title $text".lowercase(Locale.ROOT)
        if (title.isBlank() && text.isBlank()) return null

        EMAIL_PKGS[pkg]?.let { return BriefItemInfo("email", it) }
        if (pLow.contains("gmail") || (pLow.contains("mail") && !pLow.contains("voicemail"))) {
            return BriefItemInfo("email", "Email")
        }

        JOB_PKGS[pkg]?.let { return BriefItemInfo("job", it) }
        when {
            pLow.contains("workindia") -> return BriefItemInfo("job", "WorkIndia")
            pLow.contains("apna") -> return BriefItemInfo("job", "Apna")
            pLow.contains("naukri") -> return BriefItemInfo("job", "Naukri")
            pLow.contains("indeed") -> return BriefItemInfo("job", "Indeed")
            pLow.contains("internshala") -> return BriefItemInfo("job", "Internshala")
            pLow.contains("foundit") || pLow.contains("monsterindia") -> return BriefItemInfo("job", "Foundit")
            pLow.contains("linkedin") -> {
                if (JOB_TEXT_HINTS.any { combined.contains(it) }) {
                    return BriefItemInfo("job", "LinkedIn")
                }
            }
        }
        return null
    }

    fun record(c: Context, pkg: String, title: String, body: String): Boolean {
        val info = classifyNotification(pkg, title, body) ?: return false
        val tClean = title.trim().take(80)
        val bClean = body.trim().take(180)
        val lowT = tClean.lowercase(Locale.ROOT)
        // Skip noisy generic status summaries
        if (bClean.isBlank() || lowT == "syncing mail" || lowT == "downloading") return false

        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_ITEMS, "[]")) } catch (_: Exception) { JSONArray() }
        val now = System.currentTimeMillis()
        for (i in arr.length() - 1 downTo maxOf(0, arr.length() - 15)) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("pkg") == pkg && o.optString("title") == tClean && o.optString("body") == bClean &&
                now - o.optLong("ts", 0L) < DEDUP_WINDOW_MS) {
                return false
            }
        }
        arr.put(
            JSONObject()
                .put("category", info.category)
                .put("appLabel", info.appLabel)
                .put("pkg", pkg)
                .put("title", tClean)
                .put("body", bClean)
                .put("ts", now)
                .put("seen", false)
        )
        while (arr.length() > MAX_ITEMS) arr.remove(0)
        sp.edit().putString(KEY_ITEMS, arr.toString()).putLong("last_new_ts", now).apply()
        return true
    }

    fun list(c: Context, category: String? = null): List<BriefEntry> {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_ITEMS, "[]")) } catch (_: Exception) { JSONArray() }
        val out = ArrayList<BriefEntry>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val cat = o.optString("category")
            if (category != null && cat != category) continue
            out.add(
                BriefEntry(
                    category = cat,
                    appLabel = o.optString("appLabel"),
                    pkg = o.optString("pkg"),
                    title = o.optString("title"),
                    body = o.optString("body"),
                    ts = o.optLong("ts", 0L),
                    seen = o.optBoolean("seen", false)
                )
            )
        }
        return out
    }

    fun unseenCount(c: Context, category: String): Int = list(c, category).count { !it.seen }

    fun lastNewAlertAt(c: Context): Long =
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong("last_new_ts", 0L)

    fun markSeen(c: Context, category: String? = null) {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_ITEMS, "[]")) } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (category == null || o.optString("category") == category) o.put("seen", true)
        }
        sp.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    fun clear(c: Context) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
    }

    // Pure JVM-testable filter for cached email/job notifications (e.g. query = "upwork")
    fun filterEntries(entries: List<BriefEntry>, query: String, category: String? = null): List<BriefEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isBlank()) return entries.filter { category == null || it.category == category }
        val tokens = q.split(Regex("\\s+")).filter { it.length >= 2 }
        return entries.filter { e ->
            if (category != null && e.category != category) return@filter false
            val hay = "${e.appLabel} ${e.title} ${e.body}".lowercase(Locale.ROOT)
            hay.contains(q) || (tokens.isNotEmpty() && tokens.all { hay.contains(it) })
        }
    }

    fun search(c: Context, query: String, category: String? = null): List<BriefEntry> =
        filterEntries(list(c, category), query, category)

    fun formatSearch(c: Context, query: String, category: String?, lang: String): Pair<String, String> {
        val hits = search(c, query, category)
        val hi = lang == "hi"
        if (hits.isEmpty()) {
            val nlNote = if (!SarveshNotificationListener.isEnabledInSettings(c)) {
                if (hi) " Notification Access भी ON कीजिए।" else " Notification Access bhi ON kar dein."
            } else ""
            val msg = if (hi) "नोटिफिकेशन हिस्ट्री में '$query' का कोई अलर्ट नहीं मिला — सीधे Gmail सर्च खोल रहा हूँ।$nlNote"
            else "Notification history mein '$query' ka alert nahi mila — ab seedha app mein search khol raha hoon.$nlNote"
            return msg to ""
        }
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        val say = if (hi) "'$query' से जुड़े ${hits.size} अलर्ट मिले — स्क्रीन पर हैं।"
        else "'$query' ke ${hits.size} alerts mile hain — screen par rakh diye hain."
        val det = hits.take(20).joinToString("\n\n") { e ->
            "• [${e.appLabel}] (${df.format(Date(e.ts))})\n  ${e.title}\n  ${e.body}"
        }
        return say to det
    }

    fun formatDigest(c: Context, category: String?, lang: String): Pair<String, String> {
        val items = list(c, category)
        val hi = lang == "hi"
        val nlOn = SarveshNotificationListener.isEnabledInSettings(c)
        if (items.isEmpty()) {
            val note = if (!nlOn) {
                if (hi) "Email/Apna/WorkIndia alerts पढ़ने के लिए Settings में Notification Access ON कीजिए!"
                else "Email, Apna aur WorkIndia alerts padhne ke liye Control Center > Notification Access ON karo!"
            } else {
                when (category) {
                    "email" -> if (hi) "अभी कोई नया ईमेल अलर्ट नहीं है।" else "Abhi koi naya email alert nahi hai."
                    "job" -> if (hi) "अभी Apna / WorkIndia / Naukri से कोई नया जॉब अलर्ट नहीं आया है।" else "Abhi Apna / WorkIndia / Naukri se koi naya job alert nahi aaya hai. 'naukri search developer' kehkar search kar sakte ho."
                    else -> if (hi) "अभी कोई नया ईमेल या जॉब अलर्ट नहीं है।" else "Abhi koi naya email ya job alert nahi hai."
                }
            }
            return note to ""
        }
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
        val groupedJobs = items.filter { it.category == "job" }.groupBy { it.appLabel }
        val emailCnt = items.count { it.category == "email" }
        val jobCnt = items.count { it.category == "job" }

        val say = when (category) {
            "email" -> if (hi) "आपके $emailCnt ईमेल अलर्ट स्क्रीन पर हैं।" else "Aapke $emailCnt email alerts screen par hain."
            "job" -> {
                val apps = groupedJobs.entries.joinToString(", ") { "${it.key}: ${it.value.size}" }
                if (hi) "$jobCnt जॉब अलर्ट मिले हैं ($apps)।" else "$jobCnt job alerts mile hain ($apps)."
            }
            else -> if (hi) "$emailCnt ईमेल और $jobCnt जॉब अलर्ट स्क्रीन पर हैं।" else "$emailCnt emails aur $jobCnt job alerts screen par hain."
        }
        val det = items.take(15).joinToString("\n\n") { e ->
            val tag = if (e.category == "job") "JOB • ${e.appLabel}" else "EMAIL • ${e.appLabel}"
            val unread = if (!e.seen) " [NEW]" else ""
            "• [$tag]$unread (${df.format(Date(e.ts))})\n  ${e.title}\n  ${e.body}"
        }
        markSeen(c, category)
        return say to det
    }

    // Pure JVM-testable human greeting builder with time-of-day check-in + email/Apna/WorkIndia summary
    fun buildGreetingText(
        userName: String,
        hourOfDay: Int,
        emailCount: Int,
        jobCountsByApp: Map<String, Int>,
        pendingStreaks: List<String>,
        lang: String
    ): String {
        val nm = userName.trim().let { if (it.isBlank()) "sir" else "$it sir" }
        val hi = lang == "hi"
        val opener = when (hourOfDay) {
            in 5..10 -> if (hi) "गुड मॉर्निंग $nm! अच्छी नींद आई? चाय-नाश्ता हुआ?" else "Good morning $nm! Achhi neend aayi? Chai-nashta hua?"
            in 11..15 -> if (hi) "हैलो $nm! दोपहर हो गई — खाना खाया या खा रहे हो?" else "Hello $nm! Dopahar ho gayi — khana khaya ya abhi kha rahe ho?"
            in 16..19 -> if (hi) "गुड इवनिंग $nm! कैसा गया दिन? थोड़ा आराम किया?" else "Good evening $nm! Kaisa gaya din? Thoda break liya?"
            in 20..23 -> if (hi) "हैलो $nm! डिनर हो गया? आज कैसा रहा दिन?" else "Hello $nm! Dinner ho gaya? Aaj kaisa raha din?"
            else -> if (hi) "अभी तक जाग रहे हो $nm? सब ठीक है?" else "Abhi tak jaag rahe ho $nm? Sab theek hai na?"
        }

        val updates = ArrayList<String>()
        if (emailCount > 0) {
            updates.add(if (hi) "$emailCount नए ईमेल" else "$emailCount naye emails")
        }
        if (jobCountsByApp.isNotEmpty()) {
            val parts = jobCountsByApp.entries.joinToString(", ") { "${it.key} par ${it.value}" }
            updates.add(if (hi) "जॉब अलर्ट ($parts)" else "jobs ($parts)")
        }
        val updLine = if (updates.isNotEmpty()) {
            if (hi) " आपके ${updates.joinToString(" और ")} आए हैं।"
            else " Aapke ${updates.joinToString(" aur ")} aaye hain."
        } else ""

        val streakLine = if (pendingStreaks.isNotEmpty()) {
            if (hi) " ${pendingStreaks.joinToString(" और ")} स्ट्रीक बाकी है।"
            else " ${pendingStreaks.joinToString(" aur ")} streak abhi baaki hai."
        } else ""

        val tail = if (hi) " बताओ क्या कर रहे हो, या 'जॉब बताओ' कहो।" else " Batao kya kar rahe ho, ya 'jobs batao' kaho."
        return (opener + updLine + streakLine + tail).trim()
    }

    fun buildUnlockGreeting(c: Context, lang: String): String {
        val items = list(c)
        val unread = items.filter { !it.seen }.ifEmpty { items.take(8) }
        val emailCnt = unread.count { it.category == "email" }
        val jobMap = LinkedHashMap<String, Int>()
        for (it in unread) {
            if (it.category == "job") {
                jobMap[it.appLabel] = (jobMap[it.appLabel] ?: 0) + 1
            }
        }
        val pendingStreaks = ArrayList<String>()
        if (StreakPilot.resolvePackage(c, "duolingo") != null && !StreakPilot.isDoneToday(c, "duolingo")) {
            pendingStreaks.add("Duolingo")
        }
        if (StreakPilot.resolvePackage(c, "matiks") != null && !StreakPilot.isDoneToday(c, "matiks")) {
            pendingStreaks.add("Matiks")
        }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return buildGreetingText(MemoryStore.getUserName(c), hour, emailCnt, jobMap, pendingStreaks, lang)
    }

    // Natural caring human responses to everyday user life updates
    fun humanCheckInReply(raw: String, userName: String, lang: String): String? {
        val t = raw.lowercase(Locale.ROOT).trim()
        val nm = userName.trim().let { if (it.isBlank()) "sir" else "$it sir" }
        val hi = lang == "hi"
        return when {
            t.contains("khana") || t.contains("lunch") || t.contains("dinner") || t.contains("breakfast") || t.contains("nashta") || t.contains("खाना") ->
                if (hi) "वाह, आराम से खाना खाओ $nm! मैं शांत रहता हूँ — बाद में कहोगे तो ईमेल और जॉब अलर्ट बता दूँगा।"
                else "Waah, aaram se khana khao $nm! Main shant rehta hoon — khane ke baad bol dena, aapke emails aur Apna/WorkIndia jobs bata dunga."
            t.contains("padh raha") || t.contains("study kar") || t.contains("padhai") || t.contains("पढ़ रहा") ->
                if (hi) "शाबाश $nm, फोकस रखो! 25 मिनट का स्टडी टाइमर लगाना हो तो 'study mode' बोल देना।"
                else "Shabash $nm, full focus rakho! Agar timer chahiye to 'study mode' bol dena, main dhyan rakhunga."
            t.contains("thak gaya") || t.contains("neend") || t.contains("tired") || t.contains("sleepy") || t.contains("थक") ->
                if (hi) "थोड़ा पानी पीकर आराम कर लो $nm। कहो तो 'night mode' लगा दूँ?"
                else "Thoda paani pi kar aaram kar lo $nm. Kaho to 'night mode' laga doon?"
            t.contains("bore") || t.contains("bored") || t.contains("बोर") ->
                if (hi) "चलो मूड फ्रेश करते हैं $nm! Spotify पर phonk सुनोगे, Duolingo/Matiks खेलोगे या Image Studio?"
                else "Chalo mood fresh karte hain $nm! Spotify par phonk play karun, Duolingo/Matiks streak puri karein, ya Nano Banana se kuch banayein?"
            t.contains("office") || t.contains("kaam kar raha") || t.contains("busy hoon") || t.contains("काम कर") ->
                if (hi) "समझ गया $nm, मेहनत जारी रखो! ज़रूरत हो तो 'away mode on' बोल देना, मैसेज मैं संभाल लूँगा।"
                else "Samajh gaya $nm, kaam jaari rakho! Zaroorat ho to 'away mode on' bol dena, calls/messages main sambhal lunga."
            else -> null
        }
    }
}
