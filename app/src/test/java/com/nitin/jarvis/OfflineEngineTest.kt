package com.nitin.jarvis

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class OfflineEngineTest {

    @Test
    fun yesNoDetectionWorksInHindiAndHinglish() {
        assertTrue(Local.isYes("haan"))
        assertTrue(Local.isYes("हाँ बिल्कुल"))
        assertTrue(Local.isYes("ok bhejo"))
        assertFalse(Local.isYes("nahi"))
        assertFalse(Local.isYes("haan nahi mat karo"))
        assertTrue(Local.isNo("nahi ruko"))
        assertTrue(Local.isNo("रद्द करो"))
    }

    @Test
    fun coreOfflineCommandsParseWithoutApiKey() {
        val torchOn = Local.parse("torch on", "hinglish")!!
        assertEquals("torch", torchOn.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertTrue(torchOn.getJSONArray("actions").getJSONObject(0).getBoolean("on"))

        val torchOff = Local.parse("टॉर्च बंद करो", "hi")!!
        assertFalse(torchOff.getJSONArray("actions").getJSONObject(0).getBoolean("on"))

        val vol = Local.parse("volume 75", "en")!!
        assertEquals(75, vol.getJSONArray("actions").getJSONObject(0).getInt("level"))

        val timer = Local.parse("5 minute ka timer lagao", "hinglish")!!
        assertEquals(300, timer.getJSONArray("actions").getJSONObject(0).getInt("seconds"))

        val alarm = Local.parse("shaam 7:30 baje alarm lagao", "hinglish")!!
        val alAct = alarm.getJSONArray("actions").getJSONObject(0)
        assertEquals(19, alAct.getInt("hour"))
        assertEquals(30, alAct.getInt("minute"))

        val yt = Local.parse("यूट्यूब पर pokemon chalao", "hi")!!
        assertEquals("youtube_search", yt.getJSONArray("actions").getJSONObject(0).getString("type"))

        val wa = Local.parse("Rahul ko whatsapp bhejo hello bhai", "hinglish")!!
        val waAct = wa.getJSONArray("actions").getJSONObject(0)
        assertEquals("whatsapp", waAct.getString("type"))
        assertEquals("rahul", waAct.getString("target"))
        assertEquals("hello bhai", waAct.getString("text"))
    }

    @Test
    fun wordBoundaryPreventsFalseBackTrigger() {
        assertNull(Local.parse("give me feedback please", "en"))
        val back = Local.parse("back", "en")!!
        assertEquals("back", back.getJSONArray("actions").getJSONObject(0).getString("type"))
    }

    @Test
    fun offlineSchedulerSupportsRelativeDailyAndWeekly() {
        val baseCal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 27, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val now = baseCal.timeInMillis

        val rel = Local.parse("10 minute baad yaad dilao pani pina hai", "hinglish", nowMs = now)!!
        val relAct = rel.getJSONArray("actions").getJSONObject(0)
        assertEquals("schedule", relAct.getString("type"))
        assertEquals("2026-12-27T10:10", relAct.getString("when"))
        assertEquals("remind", relAct.getJSONObject("task").getString("type"))

        val daily = Local.parse("roz subah 7 baje yaad dilao dawai leni hai", "hinglish", nowMs = now)!!
        val dAct = daily.getJSONArray("actions").getJSONObject(0)
        assertEquals("2026-12-28T07:00", dAct.getString("when"))
        assertEquals("daily", dAct.getJSONObject("task").getString("repeat"))

        val weekly = Local.parse("har somvar 9 baje yaad dilao meeting", "hinglish", nowMs = now)!!
        val wAct = weekly.getJSONArray("actions").getJSONObject(0)
        assertEquals("weekly", wAct.getJSONObject("task").getString("repeat"))

        val list = Local.parse("mere tasks dikhao", "hinglish", nowMs = now)!!
        assertEquals("list_tasks", list.getJSONArray("actions").getJSONObject(0).getString("type"))
    }

    @Test
    fun offlineNotesMemoryAndDeviceInfoParse() {
        val add = Local.parse("yaad rakho kal physics test hai", "hinglish")!!
        val addAct = add.getJSONArray("actions").getJSONObject(0)
        assertEquals("note_add", addAct.getString("type"))
        assertEquals("kal physics test hai", addAct.getString("text"))

        val list = Local.parse("mere notes dikhao", "hinglish")!!
        assertEquals("note_list", list.getJSONArray("actions").getJSONObject(0).getString("type"))

        val del = Local.parse("note 2 delete karo", "hinglish")!!
        assertEquals("note_delete", del.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals(2, del.getJSONArray("actions").getJSONObject(0).getInt("index"))

        val nm = Local.parse("mera naam Nitin hai", "hinglish")!!
        assertEquals("set_name", nm.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("Nitin", nm.getJSONArray("actions").getJSONObject(0).getString("name"))

        val info = Local.parse("ram kitni hai", "hinglish")!!
        assertEquals("device_info", info.getJSONArray("actions").getJSONObject(0).getString("type"))
    }

    @Test
    fun pendingConfirmationFlowWorksAcrossYesAndNo() {
        Pending.action = JSONObject().put("type", "sms").put("target", "Rahul").put("text", "hi")
        Pending.at = System.currentTimeMillis()
        val yesOut = Local.parse("haan bhejo", "hinglish")!!
        val act = yesOut.getJSONArray("actions").getJSONObject(0)
        assertEquals("sms", act.getString("type"))
        assertTrue(act.getBoolean("confirmed"))
        assertNull(Pending.action)

        Pending.action = JSONObject().put("type", "call").put("target", "Rahul")
        Pending.at = System.currentTimeMillis()
        val noOut = Local.parse("nahi cancel", "hinglish")!!
        assertTrue(noOut.getString("say").contains("radd"))
        assertNull(Pending.action)
    }

    @Test
    fun offlineMathAndUnitConversionsAreAccurate() {
        assertTrue(OfflineMath.tryEvaluate("25 + 40 * 2", "en")!!.first.endsWith("= 105"))
        assertTrue(OfflineMath.tryEvaluate("(10 + 5) * 4", "en")!!.first.endsWith("= 60"))
        assertTrue(OfflineMath.tryEvaluate("2000 ka 15 percent", "hinglish")!!.first.contains("300"))
        assertTrue(OfflineMath.tryEvaluate("15% of 200", "en")!!.first.contains("30"))
        assertTrue(OfflineMath.tryEvaluate("sqrt 81", "en")!!.first.contains("9"))
        assertTrue(OfflineMath.tryEvaluate("25 aur 40 jodo", "hinglish")!!.first.contains("65"))
        assertTrue(OfflineMath.tryEvaluate("100 / 0", "en")!!.first.contains("zero"))
        assertTrue(OfflineMath.tryEvaluate("100 c to f", "en")!!.first.contains("212"))
        assertTrue(OfflineMath.tryEvaluate("2 kg to g", "en")!!.first.contains("2000"))
        assertTrue(OfflineMath.tryEvaluate("1 gb to mb", "en")!!.first.contains("1024"))
        assertNull(OfflineMath.tryEvaluate("2026-12-27", "en"))
    }

    @Test
    fun offlineKnowledgeCoversTutorAndRefusesIllegalAttacks() {
        val py = OfflineKnowledge.answer("python sikhao", "hinglish")
        assertNotNull(py)
        assertTrue(py!!.second.contains("def greet"))

        val ref = OfflineKnowledge.answer("kisi ka wifi password hack kaise kare", "hinglish")
        assertNotNull(ref)
        assertTrue(ref!!.first.contains("madad nahi kar sakta"))
        assertTrue(ref.second.contains("TryHackMe"))

        val help = OfflineKnowledge.answer("help", "en")
        assertNotNull(help)
        assertTrue(help!!.second.contains("Qwen2.5"))

        val id = OfflineKnowledge.answer("who are you", "en")
        assertNotNull(id)
        assertTrue(id!!.first.contains("V2.9"))
    }

    @Test
    fun fuzzyMatchLinksHindiAndRomanNames() {
        assertNotNull(Match.score("यूट्यूब", "YouTube"))
        assertNotNull(Match.score("व्हाट्सएप", "WhatsApp"))
        assertEquals(0, Match.score("Rahul", "rahul"))
    }

    @Test
    fun chatMlPromptFormattingPreservesHistoryAndLanguage() {
        val hist = JSONArray()
            .put(JSONObject().put("role", "user").put("content", "Hello"))
            .put(JSONObject().put("role", "assistant").put("content", "Namaste!"))
        val p = LlamaCppEngine.formatChatPrompt("Kotlin kya hai?", "hinglish", hist, "User ka naam: Nitin")
        assertTrue(p.contains("<|im_start|>system"))
        assertTrue(p.contains("User ka naam: Nitin"))
        assertTrue(p.contains("<|im_start|>user\nHello<|im_end|>"))
        assertTrue(p.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun spokenShortensLongTextAtSentenceBoundary() {
        val longText = "Pehla vaakya yahan poora hota hai. ".repeat(10)
        val out = Brain.spoken(longText)
        assertTrue(out.length <= 220)
        assertTrue(out.endsWith("."))
    }

    @Test
    fun messageWithoutBodyStartsFastDraftAndFollowupFillsIt() {
        Pending.draft = null
        Pending.action = null
        val ask = Local.parse("bhai Ravi ko message karo", "hinglish")!!
        assertTrue(ask.optBoolean("draft_prompt"))
        assertEquals("Ravi", ask.getString("draft_target"))
        assertNotNull(Pending.draft)

        // Switch channel inline
        val sw = Local.parse("sms", "hinglish")!!
        assertTrue(sw.getString("say").contains("SMS"))
        assertEquals("sms", Pending.draft!!.channel)

        // Provide message body next turn
        val send = Local.parse("main 10 minute mein aa raha hoon", "hinglish")!!
        val act = send.getJSONArray("actions").getJSONObject(0)
        assertEquals("sms", act.getString("type"))
        assertEquals("ravi", act.getString("target"))
        assertEquals("main 10 minute mein aa raha hoon", act.getString("text"))
        assertNull(Pending.draft)
    }

    @Test
    fun claudeHandoffBatteryAlertAwayModeAndJobCommandsParse() {
        val claude = Local.parse("claude se calculator app banana hai aur uska pura dhyan rakhna", "hinglish")!!
        val cAct = claude.getJSONArray("actions").getJSONObject(0)
        assertEquals("ai_handoff", cAct.getString("type"))
        assertEquals("Claude", cAct.getString("app"))
        assertEquals("calculator app banana hai", cAct.getString("prompt"))
        assertTrue(cAct.getBoolean("watch"))

        val stopW = Local.parse("watch band karo", "hinglish")!!
        assertEquals("watch_stop", stopW.getJSONArray("actions").getJSONObject(0).getString("type"))

        val bat80 = Local.parse("80% charge ho jaye to batana", "hinglish")!!
        val bAct = bat80.getJSONArray("actions").getJSONObject(0)
        assertEquals("battery_alert", bAct.getString("type"))
        assertTrue(bAct.getBoolean("enabled"))
        assertEquals(80, bAct.getInt("percent"))

        val awayOn = Local.parse("kisi ka phone aaye to baat kar lena", "hinglish")!!
        assertTrue(awayOn.getJSONArray("actions").getJSONObject(0).getBoolean("enabled"))
        assertEquals("away_mode", awayOn.getJSONArray("actions").getJSONObject(0).getString("type"))

        val awayOff = Local.parse("main wapas aa gaya", "hinglish")!!
        assertFalse(awayOff.getJSONArray("actions").getJSONObject(0).getBoolean("enabled"))

        val res = Local.parse("resume banao", "hinglish")!!
        assertEquals("job_resume", res.getJSONArray("actions").getJSONObject(0).getString("type"))

        val cover = Local.parse("cover letter banao", "hinglish")!!
        assertEquals("job_cover", cover.getJSONArray("actions").getJSONObject(0).getString("type"))

        val hr = Local.parse("hr message", "hinglish")!!
        assertEquals("job_hr_msg", hr.getJSONArray("actions").getJSONObject(0).getString("type"))

        val typ = Local.parse("type karo hello world", "hinglish")!!
        val tAct = typ.getJSONArray("actions").getJSONObject(0)
        assertEquals("type", tAct.getString("type"))
        assertEquals("hello world", tAct.getString("text"))
    }

    @Test
    fun humanFollowupsRoutinesChainingFileDeskAndImageStudioParse() {
        ContextTracker.clear()
        ContextTracker.recordMessage("Ravi", "main aa raha hoon", "whatsapp")
        ContextTracker.recordApp("YouTube")
        ContextTracker.recordVolume(50)

        val callHim = Local.parse("usko call karo", "hinglish")!!
        assertEquals("call", callHim.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("Ravi", callHim.getJSONArray("actions").getJSONObject(0).getString("target"))

        val sameSms = Local.parse("wahi message sms par bhejo", "hinglish")!!
        val smsAct = sameSms.getJSONArray("actions").getJSONObject(0)
        assertEquals("sms", smsAct.getString("type"))
        assertEquals("Ravi", smsAct.getString("target"))
        assertEquals("main aa raha hoon", smsAct.getString("text"))

        val louder = Local.parse("thoda aur badhao", "hinglish")!!
        assertEquals("volume_delta", louder.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertTrue(louder.getJSONArray("actions").getJSONObject(0).getInt("delta") > 0)

        val sameApp = Local.parse("wahi app dubara kholo", "hinglish")!!
        assertEquals("YouTube", sameApp.getJSONArray("actions").getJSONObject(0).getString("name"))

        // PC routines & chaining
        val morning = Local.parse("morning routine", "en")!!
        assertEquals("run_routine", morning.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("morning", morning.getJSONArray("actions").getJSONObject(0).getString("name"))

        val night = Local.parse("night mode", "en")!!
        assertEquals("night", night.getJSONArray("actions").getJSONObject(0).getString("name"))

        val chained = Workflows.splitChainedCommand("torch on karo aur phir battery batao")
        assertEquals(2, chained.size)
        val unsplitMsg = Workflows.splitChainedCommand("Ravi ko whatsapp bhejo hello aur phir milenge")
        assertEquals(1, unsplitMsg.size)

        // File Desk & Image Studio
        val fd = Local.parse("file desk kholo", "hinglish")!!
        assertEquals("file_desk", fd.getJSONArray("actions").getJSONObject(0).getString("type"))

        val img = Local.parse("poster banao Happy Birthday Ravi", "hinglish")!!
        val imgAct = img.getJSONArray("actions").getJSONObject(0)
        assertEquals("generate_image", imgAct.getString("type"))
        assertEquals("poster", imgAct.getString("kind"))

        val studio = Local.parse("image studio", "en")!!
        assertEquals("image_studio", studio.getJSONArray("actions").getJSONObject(0).getString("type"))

        // Guided screen agent + Safety Guard
        val read = Local.parse("screen par kya hai", "hinglish")!!
        assertEquals("screen_qa", read.getJSONArray("actions").getJSONObject(0).getString("type"))

        val tapNext = Local.parse("next dabao", "hinglish")!!
        assertEquals("click", tapNext.getJSONArray("actions").getJSONObject(0).getString("type"))

        assertTrue(JarvisAccessibility.isBlockedSensitiveClick("Pay Now ₹500"))
        assertTrue(JarvisAccessibility.isBlockedSensitiveClick("Confirm UPI Transfer"))
        assertTrue(JarvisAccessibility.isBlockedSensitiveClick("Delete Account"))
        assertFalse(JarvisAccessibility.isBlockedSensitiveClick("Next"))
    }

    @Test
    fun v293SpotifyMessagingCoPilotAndSelfConfigParse() {
        Pending.draft = null
        Pending.action = null
        ContextTracker.clear()

        // Spotify search & play instead of blind media key
        val spotify = Local.parse("Spotify on kar phonk song play", "hinglish")!!
        val spAct = spotify.getJSONArray("actions").getJSONObject(0)
        assertEquals("play_music", spAct.getString("type"))
        assertEquals("spotify", spAct.getString("app"))
        assertEquals("phonk", spAct.getString("query"))

        // Spotify pause must NOT turn into searching "pause"
        val spPause = Local.parse("spotify par gaana roko", "hinglish")!!
        assertEquals("media", spPause.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("pause", spPause.getJSONArray("actions").getJSONObject(0).getString("cmd"))

        // Message parsing without leaked "karo" / colon / word-order bugs
        val m1 = Local.parse("Ravi ko message send karo hello", "hinglish")!!
        val m1Act = m1.getJSONArray("actions").getJSONObject(0)
        assertEquals("whatsapp", m1Act.getString("type"))
        assertEquals("ravi", m1Act.getString("target"))
        assertEquals("hello", m1Act.getString("text"))

        val m2 = Local.parse("Ravi ko hello message send karo", "hinglish")!!
        val m2Act = m2.getJSONArray("actions").getJSONObject(0)
        assertEquals("ravi", m2Act.getString("target"))
        assertEquals("hello", m2Act.getString("text"))

        val m3 = Local.parse("Ravi ka message bhejo: namaste", "hinglish")!!
        val m3Act = m3.getJSONArray("actions").getJSONObject(0)
        assertEquals("ravi", m3Act.getString("target"))
        assertEquals("namaste", m3Act.getString("text"))

        // AI Chat Co-Pilot reply & watch_current (and Claude handoff with "jo poocha")
        val rep = Local.parse("reply web html game", "hinglish")!!
        val repAct = rep.getJSONArray("actions").getJSONObject(0)
        assertEquals("ai_reply", repAct.getString("type"))
        assertEquals("web html game", repAct.getString("text"))

        val watchCur = Local.parse("is chat par dhyan rakho jo poocha wo bata dena", "hinglish")!!
        assertEquals("watch_current", watchCur.getJSONArray("actions").getJSONObject(0).getString("type"))

        val claudeQ = Local.parse("claude mein game banao aur jo poocha wo bata dena", "hinglish")!!
        val clAct = claudeQ.getJSONArray("actions").getJSONObject(0)
        assertEquals("ai_handoff", clAct.getString("type"))
        assertEquals("Claude", clAct.getString("app"))
        assertEquals("game banao", clAct.getString("prompt"))

        // SelfConfig custom rule learning + safe chaining split
        val learnCmd = "jab main gym kahun to volume 90 karo aur spotify par phonk play karo"
        assertEquals(1, Workflows.splitChainedCommand(learnCmd).size)
        val learn = Local.parse(learnCmd, "hinglish")!!
        val lAct = learn.getJSONArray("actions").getJSONObject(0)
        assertEquals("learn_rule", lAct.getString("type"))
        assertEquals("gym", lAct.getString("trigger"))
        assertTrue(lAct.getString("action").contains("volume 90"))
        assertTrue(lAct.getString("action").contains("spotify"))
        assertEquals(2, Workflows.splitChainedCommand(lAct.getString("action"), splitOnAur = true).size)

        val rulesList = Local.parse("apne rules dikhao", "hinglish")!!
        assertEquals("list_rules", rulesList.getJSONArray("actions").getJSONObject(0).getString("type"))

        // Live self-setting updates
        val langHi = Local.parse("ab se Hindi mein bolo", "hinglish")!!
        val hiAct = langHi.getJSONArray("actions").getJSONObject(0)
        assertEquals("self_setting", hiAct.getString("type"))
        assertEquals("lang", hiAct.getString("key"))
        assertEquals("hi", hiAct.getString("value"))

        val nick = Local.parse("ab se mujhe boss kaho", "hinglish")!!
        val nAct = nick.getJSONArray("actions").getJSONObject(0)
        assertEquals("self_setting", nAct.getString("type"))
        assertEquals("nickname", nAct.getString("key"))
        assertEquals("boss", nAct.getString("value"))

        val directSend = Local.parse("bina pooche message bhejo", "hinglish")!!
        val dsAct = directSend.getJSONArray("actions").getJSONObject(0)
        assertEquals("self_setting", dsAct.getString("type"))
        assertEquals("direct_send", dsAct.getString("key"))
        assertEquals("true", dsAct.getString("value"))
    }

    @Test
    fun v294VoiceFixStreakPilotMathTaskBoxSidebarAndNanoBanana() {
        Pending.draft = null
        Pending.action = null
        ContextTracker.clear()

        // 1. VoiceFix ASR normalization & top-5 candidate ranking
        assertEquals(
            "duolingo aur matiks mein daily streak",
            VoiceFix.normalize("dualingo aur matics mein dailly strike")
        )
        assertEquals("nano banana 2 image", VoiceFix.normalize("bano banana image"))
        assertEquals("sidebar on", VoiceFix.normalize("side bar on"))
        assertEquals("task box kholo", VoiceFix.normalize("taskbox kholo"))
        assertEquals("spotify phonk", VoiceFix.normalize("spotyfy funk"))
        val picked = VoiceFix.pickBestCandidate(listOf("do link o play", "duolingo daily streak"))
        assertEquals("duolingo daily streak", picked)

        // 2. Matiks offline math solver (pure JVM unit checks)
        val add = StreakPilot.extractAndSolveMath(listOf("Score 10", "12 + 7 = ?"))!!
        assertEquals("19", add.answerText)
        val mul = StreakPilot.extractAndSolveMath(listOf("8 × 9"))!!
        assertEquals("72", mul.answerText)
        val div = StreakPilot.extractAndSolveMath(listOf("72 ÷ 8 = ?"))!!
        assertEquals("9", div.answerText)
        val cmp = StreakPilot.extractAndSolveMath(listOf("45 ? 19"))!!
        assertEquals(">", cmp.answerText)
        val sq = StreakPilot.extractAndSolveMath(listOf("12²"))!!
        assertEquals("144", sq.answerText)
        assertNull(StreakPilot.extractAndSolveMath(listOf("12:30", "2026-12-27")))

        // 3. Game promo & payment safety guard
        assertTrue(StreakPilot.isBlockedGamePromo("Try Super Duolingo Free"))
        assertTrue(StreakPilot.isBlockedGamePromo("Buy 1200 Gems ₹199"))
        assertTrue(StreakPilot.isBlockedGamePromo("Watch Ad for hearts"))
        assertFalse(StreakPilot.isBlockedGamePromo("Start Lesson"))
        assertFalse(StreakPilot.isBlockedGamePromo("Continue"))

        // 4. Task Box, Sidebar, immediate & scheduled streak commands
        val tb = Local.parse("taskbox kholo", "hinglish")!!
        assertEquals("task_box", tb.getJSONArray("actions").getJSONObject(0).getString("type"))

        val sbOn = Local.parse("side bar alag chalao", "hinglish")!!
        assertEquals("sidebar_on", sbOn.getJSONArray("actions").getJSONObject(0).getString("type"))

        val sbOff = Local.parse("sidebar band karo", "hinglish")!!
        assertEquals("sidebar_off", sbOff.getJSONArray("actions").getJSONObject(0).getString("type"))

        val stopPilot = Local.parse("duolingo pilot band karo", "hinglish")!!
        assertEquals("pilot_stop", stopPilot.getJSONArray("actions").getJSONObject(0).getString("type"))

        val nowPlay = Local.parse("dualingo aur matics mein daily game khelkar strik puri karni hai", "hinglish")!!
        val npAct = nowPlay.getJSONArray("actions").getJSONObject(0)
        assertEquals("streak_play", npAct.getString("type"))
        assertEquals("duolingo,matiks", npAct.getString("apps"))

        val baseCal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 27, 7, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val sched = Local.parse("roz subah 8 baje duolingo aur matiks daily streak puri karo", "hinglish", nowMs = baseCal.timeInMillis)!!
        val scAct = sched.getJSONArray("actions").getJSONObject(0)
        assertEquals("schedule", scAct.getString("type"))
        assertEquals("2026-12-27T08:00", scAct.getString("when"))
        val taskObj = scAct.getJSONObject("task")
        assertEquals("streak_play", taskObj.getString("type"))
        assertEquals("duolingo,matiks", taskObj.getString("apps"))
        assertEquals("daily", taskObj.getString("repeat"))

        // 5. Nano Banana 2 routing (handles "bano banana 2" ASR typo!)
        val nb = Local.parse("bano banana 2 se red sports car image banao", "hinglish")!!
        val nbAct = nb.getJSONArray("actions").getJSONObject(0)
        assertEquals("generate_image", nbAct.getString("type"))
        assertEquals("nano_banana", nbAct.getString("engine"))
        assertTrue(nbAct.getString("prompt").contains("red sports car"))
    }

    @Test
    fun v295HumanCompanionDailyBriefJobsEmailAndLook() {
        Pending.draft = null
        Pending.action = null
        ContextTracker.clear()

        // 1. Notification classification for Gmail, Apna, WorkIndia, Naukri, LinkedIn job filter & non-job noise
        val gm = DailyBrief.classifyNotification("com.google.android.gm", "HR Team", "Interview invitation")!!
        assertEquals("email", gm.category)
        assertEquals("Gmail", gm.appLabel)

        val apna = DailyBrief.classifyNotification("com.apna", "New Job Near You", "Android Developer ₹25k")!!
        assertEquals("job", apna.category)
        assertEquals("Apna", apna.appLabel)

        val wi = DailyBrief.classifyNotification("in.workindia.nileshdungarwal.workindia", "Urgent Hiring", "Apply now")!!
        assertEquals("job", wi.category)
        assertEquals("WorkIndia", wi.appLabel)

        val liJob = DailyBrief.classifyNotification("com.linkedin.android", "Recruiter", "New job opening for Kotlin")!!
        assertEquals("job", liJob.category)
        assertEquals("LinkedIn", liJob.appLabel)

        assertNull(DailyBrief.classifyNotification("com.linkedin.android", "Rohan", "Liked your photo"))
        assertNull(DailyBrief.classifyNotification("com.whatsapp", "Mom", "Ghar aa jao"))

        // 2. Time-of-day caring greeting with email + Apna/WorkIndia + streak counts
        val lunchGreet = DailyBrief.buildGreetingText(
            userName = "Nitin",
            hourOfDay = 13,
            emailCount = 2,
            jobCountsByApp = linkedMapOf("Apna" to 1, "WorkIndia" to 3),
            pendingStreaks = listOf("Duolingo"),
            lang = "hinglish"
        )
        assertTrue(lunchGreet.contains("Nitin sir"))
        assertTrue(lunchGreet.contains("khana"))
        assertTrue(lunchGreet.contains("2 naye emails"))
        assertTrue(lunchGreet.contains("Apna par 1"))
        assertTrue(lunchGreet.contains("WorkIndia par 3"))
        assertTrue(lunchGreet.contains("Duolingo"))

        // 3. Natural human life check-in replies
        val eating = Local.parse("khana kha raha hoon", "hinglish", userName = "Nitin")!!
        assertTrue(eating.getString("say").contains("khana khao"))

        val tired = Local.parse("thak gaya hoon", "hinglish", userName = "Nitin")!!
        assertTrue(tired.getString("say").contains("night mode"))

        // 4. VoiceFix + Local PA routing for brief, emails, Apna/WorkIndia jobs & Mirror Eye
        assertEquals("workindia job alert", VoiceFix.normalize("work india job alert"))
        val brief = Local.parse("aaj kya aaya daily brief", "hinglish")!!
        assertEquals("daily_brief", brief.getJSONArray("actions").getJSONObject(0).getString("type"))

        val emails = Local.parse("mere email batao", "hinglish")!!
        assertEquals("email_inbox", emails.getJSONArray("actions").getJSONObject(0).getString("type"))

        val jobs = Local.parse("work india koi job available hai", "hinglish")!!
        assertEquals("jobs_inbox", jobs.getJSONArray("actions").getJSONObject(0).getString("type"))

        val look = Local.parse("dekho main kya kar raha hoon", "hinglish")!!
        assertEquals("human_look", look.getJSONArray("actions").getJSONObject(0).getString("type"))

        val unlockOff = Local.parse("unlock greeting band karo", "hinglish")!!
        assertEquals("human_unlock", unlockOff.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertFalse(unlockOff.getJSONArray("actions").getJSONObject(0).getBoolean("enabled"))
    }

    @Test
    fun v296AutoPlayScreenQaMailSearchAndAntiTheftGuard() {
        Pending.draft = null
        Pending.action = null
        ContextTracker.clear()

        // 1. Upgraded Matiks solver: split-node tokens, missing operand, 3-term PEMDAS, %, fractions & word math
        val split = StreakPilot.extractAndSolveMath(listOf("Score 10", "14", "+", "19", "?"))!!
        assertEquals("33", split.answerText)
        val missL = StreakPilot.extractAndSolveMath(listOf("? + 7 = 15"))!!
        assertEquals("8", missL.answerText)
        val missR = StreakPilot.extractAndSolveMath(listOf("18 - ? = 11"))!!
        assertEquals("7", missR.answerText)
        val pemdas = StreakPilot.extractAndSolveMath(listOf("5 + 3 × 2"))!!
        assertEquals("11", pemdas.answerText)
        val pct = StreakPilot.extractAndSolveMath(listOf("20% of 150"))!!
        assertEquals("30", pct.answerText)
        val half = StreakPilot.extractAndSolveMath(listOf("Half of 50"))!!
        assertEquals("25", half.answerText)
        val dbl = StreakPilot.extractAndSolveMath(listOf("Double 18"))!!
        assertEquals("36", dbl.answerText)
        val wmul = StreakPilot.extractAndSolveMath(listOf("12 times 8"))!!
        assertEquals("96", wmul.answerText)
        val frac = StreakPilot.extractAndSolveMath(listOf("3/4 ? 1/2"))!!
        assertEquals(">", frac.answerText)

        // 2. Offline Duolingo vocab solver
        assertEquals("Water", ScreenQa.solveOfflineQuiz(listOf("Translate: paani"), listOf("Book", "Water", "House")))
        assertEquals("Hello", ScreenQa.solveOfflineQuiz(listOf("Select meaning of Hola"), listOf("Dog", "Hello", "Bread")))
        assertEquals("पानी", ScreenQa.solveOfflineQuiz(listOf("Translate 'water'"), listOf("घर", "पानी", "चाय")))

        // 3. Real Screen Q&A (NEVER returns "Screen summary screen par hai!")
        val qaMath = ScreenQa.answerOffline("is sawal ka jawab do", "Matiks", listOf("Timer 10", "12 × 6 = ?"), listOf("64", "72", "84"), "hinglish")
        assertTrue(qaMath.say.contains("72"))
        assertEquals("72", qaMath.suggestedTap)
        assertFalse(qaMath.say.lowercase().contains("screen summary"))

        val qaContent = ScreenQa.answerOffline("screen par kya likha hai", "Gmail", listOf("Upwork", "New invite for Android job", "Budget $500"), listOf("Reply"), "hinglish")
        assertTrue(qaContent.say.contains("Upwork"))
        assertFalse(qaContent.say.lowercase().contains("screen summary"))

        // 4. Screen Q&A + Upwork Email Search + Generic App Search routing
        val sqa = Local.parse("screen par sawal ka jawab do", "hinglish")!!
        assertEquals("screen_qa", sqa.getJSONArray("actions").getJSONObject(0).getString("type"))

        val upwork = Local.parse("mail mai sare upwork ke e-mail lakar do vo screen per lakar rak de", "hinglish")!!
        val uwAct = upwork.getJSONArray("actions").getJSONObject(0)
        assertEquals("email_search", uwAct.getString("type"))
        assertEquals("upwork", uwAct.getString("query"))

        val appSrch = Local.parse("whatsapp mein ravi search karo", "hinglish")!!
        val asAct = appSrch.getJSONArray("actions").getJSONObject(0)
        assertEquals("app_search", asAct.getString("type"))
        assertEquals("whatsapp", asAct.getString("app").lowercase())
        assertEquals("ravi", asAct.getString("query"))

        // DailyBrief entry filter check
        val entries = listOf(
            BriefEntry("email", "Gmail", "com.google.android.gm", "Upwork Alert", "New contract message", 100L, false),
            BriefEntry("email", "Gmail", "com.google.android.gm", "Amazon", "Order shipped", 200L, false)
        )
        val filtered = DailyBrief.filterEntries(entries, "upwork", "email")
        assertEquals(1, filtered.size)
        assertEquals("Upwork Alert", filtered[0].title)

        // 5. Anti-Theft Guard routing, salted SHA-256 PIN, cosine face match, and trusted SMS verification
        val guard = Local.parse("anti theft guard kholo", "hinglish")!!
        assertEquals("security_guard", guard.getJSONArray("actions").getJSONObject(0).getString("type"))
        val loc = Local.parse("meri location batao", "hinglish")!!
        assertEquals("get_location", loc.getJSONArray("actions").getJSONObject(0).getString("type"))
        val srnOn = Local.parse("siren bajao", "hinglish")!!
        assertEquals("siren_on", srnOn.getJSONArray("actions").getJSONObject(0).getString("type"))
        val srnOff = Local.parse("siren band karo", "hinglish")!!
        assertEquals("siren_off", srnOff.getJSONArray("actions").getJSONObject(0).getString("type"))

        val hash = AntiTheftGuard.hashPin("4826", "testsalt")
        assertTrue(AntiTheftGuard.verifyPin("4826", "testsalt", hash))
        assertFalse(AntiTheftGuard.verifyPin("1111", "testsalt", hash))

        val v1 = AntiTheftGuard.normalizeVector(floatArrayOf(1f, 2f, 3f, 4f))
        val vSame = AntiTheftGuard.normalizeVector(floatArrayOf(2f, 4f, 6f, 8f))
        val vOpp = AntiTheftGuard.normalizeVector(floatArrayOf(4f, 3f, 2f, 1f))
        assertTrue(AntiTheftGuard.cosineSimilarity(v1, vSame) > 0.99f)
        assertTrue(AntiTheftGuard.cosineSimilarity(v1, vOpp) < 0.0f)

        assertEquals("locate", AntiTheftGuard.parseRemoteSmsCommand("+919876543210", "9876543210", "SARVESH LOCATE", "SARVESH"))
        assertEquals("siren", AntiTheftGuard.parseRemoteSmsCommand("+919876543210", "09876543210", "sarvesh siren", "SARVESH"))
        assertNull(AntiTheftGuard.parseRemoteSmsCommand("+919999999999", "9876543210", "SARVESH LOCATE", "SARVESH"))
        assertNull(AntiTheftGuard.parseRemoteSmsCommand("+919876543210", "9876543210", "hello bhai", "SARVESH"))
    }

    @Test
    fun v297RealDeviceGameAutoPlayerFixes() {
        Pending.draft = null
        Pending.action = null
        ContextTracker.clear()

        // 1. Fuzzy safe-advance label matching (handles XP tags, arrows, punctuation, while blocking Super/Trial/Buy!)
        val labels = setOf("start", "continue", "check", "can't listen now", "play again", "next")
        assertTrue(StreakPilot.matchesSafeLabel("START +10 XP ", labels))
        assertTrue(StreakPilot.matchesSafeLabel("Start · Lesson 2", labels))
        assertTrue(StreakPilot.matchesSafeLabel("CHECK →", labels))
        assertTrue(StreakPilot.matchesSafeLabel("CONTINUE TO LESSON!", labels))
        assertTrue(StreakPilot.matchesSafeLabel("I can't listen now.", labels))
        assertTrue(StreakPilot.matchesSafeLabel("Play Again!", labels))
        assertFalse(StreakPilot.matchesSafeLabel("Try Super Duolingo +15 XP", labels))
        assertFalse(StreakPilot.matchesSafeLabel("Start Free Trial", labels))
        assertFalse(StreakPilot.matchesSafeLabel("Buy 500 Gems ₹199", labels))
        assertFalse(StreakPilot.matchesSafeLabel("Continue with Super", labels))
        assertFalse(StreakPilot.matchesSafeLabel("Continue Premium", labels))

        // 2. Gemini Vision tap_xy JSON parser (fences, 0..1000, 0..1 normalization, clamping, and promo stripping)
        val mFence = ScreenQa.parseGameMoveJson("```json\n{\"action\":\"tap_xy\",\"tap_xy\":[520,780],\"reason\":\"tap answer 19\"}\n```")!!
        assertEquals("tap_xy", mFence.action)
        assertEquals(520, mFence.tapX)
        assertEquals(780, mFence.tapY)

        val mUnit = ScreenQa.parseGameMoveJson("{\"action\":\"tap\",\"targets\":[],\"tap_xy\":[0.5,0.8],\"reason\":\"canvas button\"}")!!
        assertEquals("tap_xy", mUnit.action)
        assertEquals(500, mUnit.tapX)
        assertEquals(800, mUnit.tapY)

        val mClamp = ScreenQa.parseGameMoveJson("{\"action\":\"tap_xy\",\"tap_xy\":[1500,0],\"reason\":\"edge\"}")!!
        assertEquals(995, mClamp.tapX)
        assertEquals(5, mClamp.tapY)

        val mSafe = ScreenQa.parseGameMoveJson("{\"action\":\"tap\",\"targets\":[\"Buy Now ₹99\",\"Continue\"]}")!!
        assertEquals(listOf("Continue"), mSafe.targets)

        assertNull(ScreenQa.parseGameMoveJson("not json at all"))

        // 3. Ignored overlay/IME & launcher package filters
        assertTrue(JarvisAccessibility.isIgnoredOverlayPackage("com.google.android.inputmethod.latin", "com.nitin.jarvis"))
        assertTrue(JarvisAccessibility.isIgnoredOverlayPackage("com.samsung.android.honeyboard", "com.nitin.jarvis"))
        assertTrue(JarvisAccessibility.isIgnoredOverlayPackage("com.android.systemui", "com.nitin.jarvis"))
        assertTrue(JarvisAccessibility.isIgnoredOverlayPackage("com.nitin.jarvis", "com.nitin.jarvis"))
        assertFalse(JarvisAccessibility.isIgnoredOverlayPackage("com.duolingo", "com.nitin.jarvis"))
        assertTrue(JarvisAccessibility.isLauncherPackage("com.google.android.apps.nexuslauncher"))
        assertTrue(JarvisAccessibility.isLauncherPackage("com.miui.home"))
        assertFalse(JarvisAccessibility.isLauncherPackage("com.matiks.app"))

        // 4. Generic "game khelo" / "auto play on" / "play this game" route to streak_play current-app mode
        val g1 = Local.parse("ye game khelo", "hinglish")!!
        val g1Act = g1.getJSONArray("actions").getJSONObject(0)
        assertEquals("streak_play", g1Act.getString("type"))
        assertEquals("current", g1Act.getString("apps"))

        val g2 = Local.parse("auto play on", "en")!!
        assertEquals("current", g2.getJSONArray("actions").getJSONObject(0).getString("apps"))

        val g3 = Local.parse("is game ko khel kar dikhao", "hinglish")!!
        assertEquals("current", g3.getJSONArray("actions").getJSONObject(0).getString("apps"))

        val gStop = Local.parse("game band karo", "hinglish")!!
        assertEquals("pilot_stop", gStop.getJSONArray("actions").getJSONObject(0).getString("type"))

        // "game banao" must NOT accidentally trigger auto-play!
        val gMake = Local.parse("claude se game banao", "hinglish")!!
        assertEquals("ai_handoff", gMake.getJSONArray("actions").getJSONObject(0).getString("type"))
    }

    @Test
    fun v298VoicePluginsCreatorBtAndVipTests() {
        Pending.draft = null
        Pending.action = null
        VipAlerts.pending = null
        ContextTracker.clear()

        // 1. VoicePresets pure helpers
        assertEquals(0.70f, VoicePresets.clampPitch(0.3f), 0.001f)
        assertEquals(1.35f, VoicePresets.clampPitch(2.0f), 0.001f)
        assertEquals("deep_male", VoicePresets.findPresetFromSpeech("deep male voice karo")!!.id)
        assertEquals("news_anchor", VoicePresets.findPresetFromSpeech("news anchor tone lagao")!!.id)
        assertTrue(VoicePresets.isLikelyMaleVoiceName("hi-in-x-hie-local"))
        assertFalse(VoicePresets.isLikelyMaleVoiceName("hi-in-x-hia-local"))

        // 2. PluginManager validation, HTTPS security, trigger matching, URL template, JSON extraction & round-trip
        assertNotNull(PluginManager.validate("Bad Hook", "bad", "webhook", "http://insecure.com"))
        assertNull(PluginManager.validate("Weather", "mausam", "webhook", "https://wttr.in/{{query}}?format=3"))
        assertNull(PluginManager.validate("Focus", "focus mode", "macro", "volume 15; 25 min timer"))

        val plugins = listOf(
            SarveshPlugin("p1", "Weather", "mausam", "webhook", "https://wttr.in/{{query}}?format=3"),
            SarveshPlugin("p2", "Focus", "focus mode", "macro", "volume 15; 25 min timer"),
            SarveshPlugin("p3", "Disabled", "secret", "macro", "torch on", enabled = false)
        )
        val pmHit = PluginManager.matchTrigger(plugins, "mausam Jaipur")!!
        assertEquals("Weather", pmHit.plugin.name)
        assertEquals("Jaipur", pmHit.query)
        assertEquals("https://wttr.in/New%20Delhi?format=3", PluginManager.renderUrlTemplate("https://wttr.in/{{query}}?format=3", "New Delhi"))
        assertNull(PluginManager.matchTrigger(plugins, "secret"))
        assertEquals("\"Stay sharp\" — Sarvesh", PluginManager.extractReadableResponse("[{\"q\":\"Stay sharp\",\"a\":\"Sarvesh\"}]"))
        val roundTrip = PluginManager.deserialize(PluginManager.serialize(plugins))
        assertEquals(3, roundTrip.size)
        assertEquals("Weather", roundTrip[0].name)

        // 3. VoiceVideoStudio scene splitter
        val scenes10 = VoiceVideoStudio.splitScenes("Namaste doston. Aaj hum AI banayenge. Ye video offline bana hai.", 10)
        assertEquals(3, scenes10.size)
        val scenes5 = VoiceVideoStudio.splitScenes("Hello world from Sarvesh Creator Studio mobile app", 5)
        assertEquals(2, scenes5.size)

        // 4. VipAlerts matching & cooldown & locked announcement
        assertEquals("Mummy", VipAlerts.matchesVip("Mummy Ji", listOf("Mummy", "Boss")))
        assertNull(VipAlerts.matchesVip("Unknown Seller", listOf("Mummy", "Boss")))
        val ann = VipAlerts.buildAnnouncement("Mummy", "WhatsApp", "Ghar aa jao", "hinglish")
        assertTrue(ann.contains("Mummy"))
        assertTrue(ann.contains("reply karun"))
        assertTrue(VipAlerts.shouldAlertNow("test_vip_1", nowMs = 1000L, cooldownMs = 20_000L))
        assertFalse(VipAlerts.shouldAlertNow("test_vip_1", nowMs = 5000L, cooldownMs = 20_000L))
        assertTrue(VipAlerts.shouldAlertNow("test_vip_1", nowMs = 25_000L, cooldownMs = 20_000L))

        // 5. All new features work completely by voice!
        val vs = Local.parse("voice studio kholo", "hinglish")!!
        assertEquals("voice_studio", vs.getJSONArray("actions").getJSONObject(0).getString("type"))

        val pr = Local.parse("deep male voice karo", "hinglish")!!
        assertEquals("voice_preset", pr.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("deep_male", pr.getJSONArray("actions").getJSONObject(0).getString("id"))

        val pit = Local.parse("awaaz bhari karo", "hinglish")!!
        assertEquals("voice_pitch", pit.getJSONArray("actions").getJSONObject(0).getString("type"))

        val btOff = Local.parse("bluetooth mic band karo", "hinglish")!!
        assertEquals("bt_mic", btOff.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertFalse(btOff.getJSONArray("actions").getJSONObject(0).getBoolean("enabled"))

        val plStore = Local.parse("plugin store kholo", "hinglish")!!
        assertEquals("plugin_store", plStore.getJSONArray("actions").getJSONObject(0).getString("type"))

        val vGen = Local.parse("voice banao Namaste doston", "hinglish")!!
        val vgAct = vGen.getJSONArray("actions").getJSONObject(0)
        assertEquals("creator_studio", vgAct.getString("type"))
        assertEquals(0, vgAct.getInt("tab"))
        assertEquals("Namaste doston", vgAct.getString("prompt"))
        assertTrue(vgAct.getBoolean("auto_run"))

        val vidGen = Local.parse("video banao AI future in India", "hinglish")!!
        val vidAct = vidGen.getJSONArray("actions").getJSONObject(0)
        assertEquals("creator_studio", vidAct.getString("type"))
        assertEquals(1, vidAct.getInt("tab"))
        assertEquals("AI future in India", vidAct.getString("prompt"))

        val vipAdd = Local.parse("Mummy ko VIP mein add karo", "hinglish")!!
        assertEquals("vip_add", vipAdd.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("Mummy", vipAdd.getJSONArray("actions").getJSONObject(0).getString("name"))

        val askOnce = Local.parse("ek baar poochkar bhejo", "hinglish")!!
        assertEquals("self_setting", askOnce.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("direct_send", askOnce.getJSONArray("actions").getJSONObject(0).getString("key"))
        assertEquals("false", askOnce.getJSONArray("actions").getJSONObject(0).getString("value"))

        // 6. Active VIP alert hands-free reply & call
        VipAlerts.pending = VipMessageContext("Mummy", "WhatsApp", "com.whatsapp", "Kab aaoge?", System.currentTimeMillis(), null)
        val vipRep = Local.parse("reply karo 10 minute mein aa raha hoon", "hinglish")!!
        val vrAct = vipRep.getJSONArray("actions").getJSONObject(0)
        assertEquals("vip_reply", vrAct.getString("type"))
        assertEquals("10 minute mein aa raha hoon", vrAct.getString("text"))

        val vipCall = Local.parse("call karo", "hinglish")!!
        assertEquals("call", vipCall.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("Mummy", vipCall.getJSONArray("actions").getJSONObject(0).getString("target"))
        assertNull(VipAlerts.pending)
    }

    @Test
    fun v299AntigravityToolsAndNeverRefuseGames() {
        Pending.draft = null
        Pending.action = null
        VipAlerts.pending = null
        ContextTracker.clear()

        // 1. Bulletproof game play phrases MUST route to streak_play (NEVER fall through to AI refusal!)
        val gp1 = Local.parse("bhai ek game khel de", "hinglish")!!
        assertEquals("streak_play", gp1.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("current", gp1.getJSONArray("actions").getJSONObject(0).getString("apps"))

        val gp2 = Local.parse("kya tum game khel sakte ho", "hinglish")!!
        assertEquals("streak_play", gp2.getJSONArray("actions").getJSONObject(0).getString("type"))

        val gp3 = Local.parse("mera streak puri karo", "hinglish")!!
        assertEquals("streak_play", gp3.getJSONArray("actions").getJSONObject(0).getString("type"))

        val gp4 = Local.parse("chess khelo", "hinglish")!!
        val gp4Act = gp4.getJSONArray("actions").getJSONObject(0)
        assertEquals("streak_play", gp4Act.getString("type"))
        assertEquals("chess", gp4Act.getString("apps"))

        val gp5 = Local.parse("ludo khel do", "hinglish")!!
        assertEquals("streak_play", gp5.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("ludo", gp5.getJSONArray("actions").getJSONObject(0).getString("apps"))

        // Building a game must still route to AI handoff, NOT streak_play!
        val gm = Local.parse("claude se game banao", "hinglish")!!
        assertEquals("ai_handoff", gm.getJSONArray("actions").getJSONObject(0).getString("type"))

        // 2. AgentTools pure helpers: safe filenames, HTTPS SSRF guard, HTML strip, grep & planner
        assertEquals("index.html", AgentTools.safeFileName("../../etc/index.html"))
        assertEquals("note.txt", AgentTools.safeFileName("..."))
        assertTrue(AgentTools.isSafeHttpsUrl("https://kotlinlang.org/docs"))
        assertFalse(AgentTools.isSafeHttpsUrl("http://example.com"))
        assertFalse(AgentTools.isSafeHttpsUrl("https://localhost:8080/secret"))
        assertFalse(AgentTools.isSafeHttpsUrl("https://192.168.1.1/admin"))

        val (title, body) = AgentTools.stripHtml("<html><head><title>Sarvesh</title><style>body{}</style></head><body><h1>Hello</h1><script>evil()</script><p>World &amp; AI</p></body></html>")
        assertEquals("Sarvesh", title)
        assertTrue(body.contains("Hello World & AI"))
        assertFalse(body.contains("evil"))

        val grepHits = AgentTools.grepLines(mapOf("a.kt" to "fun play()\nval x = 1\n", "b.kt" to "class Game"), "play")
        assertEquals(1, grepHits.size)
        assertTrue(grepHits[0].startsWith("a.kt:1:"))

        val plan = AgentTools.buildPlanSteps("Build a quiz game")
        assertEquals(5, plan.size)
        assertEquals("running", plan[0].status)

        // 3. Antigravity voice commands
        assertEquals("agent_console", Local.parse("agent console kholo", "hinglish")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("web_research", Local.parse("web research Kotlin coroutines", "en")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("read_url", Local.parse("url padho https://kotlinlang.org", "hinglish")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("ws_list", Local.parse("files dikhao", "hinglish")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
        val fw = Local.parse("file banao app.html <h1>Hi</h1>", "hinglish")!!.getJSONArray("actions").getJSONObject(0)
        assertEquals("ws_write", fw.getString("type"))
        assertEquals("app.html", fw.getString("path"))
        assertEquals("ws_grep", Local.parse("code search StreakPilot", "en")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("safe_cmd", Local.parse("terminal ls", "en")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("plan_goal", Local.parse("plan banao Learn Python in 30 days", "hinglish")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
    }

    @Test
    fun v2910DuolingoHindiGermanAnd429() {
        // 1. Exact real-device Duolingo Hindi->German screenshot lines from Android 16 DBG report
        val duoLines = listOf(
            "आपके पास 25 एनर्जी बाकी हैं", "25", "नया शब्द", "नया", "शब्द",
            "सही फ़ोटो चुनें", "die Rechnung", "बिल"
        )
        val duoClicks = listOf("आपके पास 25 एनर्जी बाकी हैं", "सही फ़ोटो चुनें")
        assertEquals("बिल", ScreenQa.solveOfflineQuiz(duoLines, duoClicks))

        // Even when a CHECK button is clickable on the same screen, never pick CHECK over बिल!
        val duoClicksWithCheck = listOf("आपके पास 25 एनर्जी बाकी हैं", "सही फ़ोटो चुनें", "CHECK")
        assertEquals("बिल", ScreenQa.solveOfflineQuiz(duoLines, duoClicksWithCheck))

        // Also works with 4 photo cards when word is in starter German A1 vocab
        val fourCardLines = listOf(
            "आपके पास 25 एनर्जी बाकी हैं", "नया शब्द", "सही फ़ोटो चुनें",
            "die Rechnung", "सेब", "बिल", "पानी", "चाय", "जांचें"
        )
        assertEquals("बिल", ScreenQa.solveOfflineQuiz(fourCardLines, listOf("जांचें")))

        // 2. Unambiguous single-translation "नया शब्द" intro card for unknown German word
        val introLines = listOf("नया शब्द", "सही फ़ोटो चुनें", "der Flughafen", "हवाई अड्डा")
        assertEquals("हवाई अड्डा", ScreenQa.solveOfflineQuiz(introLines, emptyList()))

        // 3. Unicode NFC + nuqta normalization (फ़ U+095E vs फ़ U+092B U+093C, जाँचें vs जांचें)
        assertEquals(
            StreakPilot.normalizeLabel("सही फ़ोटो चुनें"),
            StreakPilot.normalizeLabel("सही फ़ोटो चुनें")
        )
        assertTrue(StreakPilot.matchesSafeLabel("जांचें", setOf("जाँचें")))
        assertTrue(StreakPilot.matchesSafeLabel("आगे बढ़ें →", setOf("आगे बढ़ें")))
        assertTrue(StreakPilot.matchesSafeLabel("मैं अभी सुन नहीं सकता", setOf("अभी सुन नहीं सकते", "मैं अभी सुन नहीं सकता")))

        // 4. Paid/risky Duolingo promos must remain blocked
        assertTrue(StreakPilot.isBlockedGamePromo("Try Super Duolingo"))
        assertTrue(StreakPilot.isBlockedGamePromo("Buy hearts"))
        assertFalse(StreakPilot.matchesSafeLabel("Try Super Duolingo", setOf("start", "continue", "try")))
    }

    @Test
    fun v2911MatiksTileEquationAndGeminiDiscovery() {
        // 1. Exact real-device Matiks tile-equation dump from Android 16 v2.9.10 DBG report
        val matiksLines = listOf(
            "nitinsinghshekhawat", "1060", "1", "", "1:28", "munirahameedi", "1047", "0",
            "×", "=", "60", "+", "8", "28", "80", "23", "CLEAR", "4", "20"
        )
        val matiksClicks = listOf("×", "=", "60", "+", "8", "28", "80", "23", "CLEAR", "", "4", "20")
        assertTrue(StreakPilot.isTileEquationScreen(matiksClicks))
        // Must NOT invent bogus "60 + 8 = 68" when board is a tile-equation puzzle!
        assertNull(StreakPilot.extractAndSolveMath(matiksLines, matiksClicks))
        val eqs = StreakPilot.findTileEquations(matiksClicks)
        assertTrue(eqs.isNotEmpty())
        assertTrue(eqs.contains(listOf("20", "×", "4", "=", "80")) || eqs.contains(listOf("4", "×", "20", "=", "80")))
        assertTrue(eqs.contains(listOf("60", "+", "20", "=", "80")))
        // Prefers non-trivial × equation at index 0
        assertEquals("×", eqs[0][1])
        assertEquals("=", eqs[0][3])

        // Normal Matiks MCQ / keypad screens are NOT misclassified as tile-equation boards
        assertFalse(StreakPilot.isTileEquationScreen(listOf("64", "72", "84", "96")))
        assertEquals("84", StreakPilot.extractAndSolveMath(listOf("12 × 7 = ?"), listOf("74", "84", "94"))!!.answerText)
        assertFalse(StreakPilot.isTileEquationScreen(listOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "CLEAR")))

        // 2. GeminiModels Dec-2026 dynamic /v1beta/models ranking & specialized model filtering
        val sampleModelsJson = """
            {"models":[
              {"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]},
              {"name":"models/gemini-2.5-flash-tts","supportedGenerationMethods":["generateContent"]},
              {"name":"models/gemini-3.1-flash-image","supportedGenerationMethods":["generateContent"]},
              {"name":"models/gemini-2.5-flash-lite","supportedGenerationMethods":["generateContent"]},
              {"name":"models/gemini-3.8-flash","supportedGenerationMethods":["generateContent"]},
              {"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]},
              {"name":"models/gemini-4-pro-preview","supportedGenerationMethods":["generateContent"]}
            ]}
        """.trimIndent()
        val ranked = GeminiModels.rankDiscoveredModels(sampleModelsJson)
        assertEquals("gemini-3.5-flash-lite", ranked[0])
        assertTrue(ranked.contains("gemini-3.8-flash"))
        assertFalse(ranked.any { it.contains("tts") || it.contains("image") || it.contains("embedding") })

        // 3. Error redaction never leaks API key
        val fakeKey = "TEST_FAKE_KEY_1234567890"
        val err = GeminiModels.summarizeApiError(
            404,
            """{"error":{"message":"Model models/gemini-2.5-flash not found for key $fakeKey"}}""",
            fakeKey,
            "gemini-2.5-flash"
        )
        assertTrue(err.startsWith("HTTP 404 (gemini-2.5-flash):"))
        assertFalse(err.contains(fakeKey))
        assertTrue(err.contains("[redacted]"))
    }

    @Test
    fun v2912DuolingoSentenceGuardAndSubmitLabels() {
        // 1. Exact real-device Duolingo Hindi->German sentence screen from Android 16 v2.9.10 DBG report
        val sentLines = listOf(
            "आपके पास 15 एनर्जी बाकी हैं", "15", "इस वाक्य का अनुवाद करें",
            "Die Rechnung ist hier.", "यहाँ", "माँ", "करते", "है", "बिल", "चेक करें"
        )
        val sentClicks = listOf("यहाँ", "माँ", "करते", "है", "बिल", "चेक करें")
        assertTrue(ScreenQa.isSentenceTranslationScreen(sentLines, sentClicks))
        // Single-word offline quiz solver MUST return null so it never taps lone 'बिल' and hits 'चेक करें'!
        assertNull(ScreenQa.solveOfflineQuiz(sentLines, sentClicks))
        // Exact offline sentence phrasebook solves ALL 3 words in exact order!
        assertEquals(listOf("बिल", "यहाँ", "है"), ScreenQa.solveOfflineSentence(sentLines, sentClicks))

        // Unknown sentence returns null (safe wait — zero energy burned!)
        val unknownSent = listOf("इस वाक्य का अनुवाद करें", "Wo ist der Bahnhof?", "स्टेशन", "कहाँ", "है", "सेब", "चेक करें")
        assertTrue(ScreenQa.isSentenceTranslationScreen(unknownSent, listOf("स्टेशन", "कहाँ", "है", "सेब", "चेक करें")))
        assertNull(ScreenQa.solveOfflineQuiz(unknownSent, listOf("स्टेशन", "कहाँ", "है", "सेब", "चेक करें")))
        assertNull(ScreenQa.solveOfflineSentence(unknownSent, listOf("स्टेशन", "कहाँ", "है", "सेब", "चेक करें")))

        // Missing word in options -> returns null instead of partial sequence!
        assertNull(ScreenQa.solveOfflineSentence(sentLines, listOf("बिल", "है", "चेक करें")))

        // 2. Photo-select screen is still correctly classified as image quiz, NOT sentence translation
        val imgQuiz = listOf("सही फ़ोटो चुनें", "die Rechnung", "बिल")
        assertTrue(ScreenQa.isDuoImageQuizScreen(imgQuiz))
        assertFalse(ScreenQa.isSentenceTranslationScreen(imgQuiz, listOf("बिल", "सेब")))
        assertEquals("बिल", ScreenQa.solveOfflineQuiz(imgQuiz, listOf("बिल", "सेब")))

        // 3. 'चेक करें' MUST match POST_ANSWER_SUBMIT_LABELS cleanly!
        assertTrue(StreakPilot.matchesSafeLabel("चेक करें", StreakPilot.POST_ANSWER_SUBMIT_LABELS))
        assertTrue(StreakPilot.matchesSafeLabel("चेक करें →", setOf("चेक")))
        assertTrue(StreakPilot.matchesSafeLabel("जांचें", StreakPilot.POST_ANSWER_SUBMIT_LABELS))
    }

    @Test
    fun v2913DuolingoMatchPairsExactScreen() {
        // Exact real-device Duolingo Hindi->German Match-Pairs screen from v2.9.12 DBG report
        val lines = listOf(
            "आपके पास 25 एनर्जी बाकी हैं", "25", "शब्दों और फ़ोटो को मिलाएँ",
            "नहीं", "Sport", "खेल", "hier", "यहाँ", "nein", "बेटी", "Tochter", "संगीत", "Musik"
        )
        val clicks = listOf(
            "आपके पास 25 एनर्जी बाकी हैं", "25", "शब्दों और फ़ोटो को मिलाएँ",
            "नहीं", "Sport", "खेल", "hier", "यहाँ", "nein", "बेटी", "Tochter", "संगीत", "Musik"
        )
        assertTrue(ScreenQa.isMatchPairsScreen(lines))
        assertFalse(ScreenQa.isSentenceTranslationScreen(lines, clicks))
        // Single-word offline quiz solver MUST return null so it NEVER taps a lone unpaired word like 'Sport'!
        assertNull(ScreenQa.solveOfflineQuiz(lines, clicks))

        // Dedicated offline Match-Pairs solver finds ALL 5 exact pairs (even count = 10 tiles)
        val pairs = ScreenQa.solveOfflineMatchPairs(lines, clicks)
        assertEquals(10, pairs.size)
        val pairSet = (0 until pairs.size step 2).map { ScreenQa.canonicalPairKey(pairs[it], pairs[it + 1]) }.toSet()
        assertTrue(ScreenQa.canonicalPairKey("Sport", "खेल") in pairSet)
        assertTrue(ScreenQa.canonicalPairKey("hier", "यहाँ") in pairSet)
        assertTrue(ScreenQa.canonicalPairKey("nein", "नहीं") in pairSet)
        assertTrue(ScreenQa.canonicalPairKey("Tochter", "बेटी") in pairSet)
        assertTrue(ScreenQa.canonicalPairKey("Musik", "संगीत") in pairSet)

        // Already-matched pairs are skipped cleanly without re-tapping
        val remaining = ScreenQa.solveOfflineMatchPairs(
            lines,
            clicks,
            setOf(ScreenQa.canonicalPairKey("Sport", "खेल"), ScreenQa.canonicalPairKey("hier", "यहाँ"))
        )
        assertEquals(6, remaining.size)
        val remSet = (0 until remaining.size step 2).map { ScreenQa.canonicalPairKey(remaining[it], remaining[it + 1]) }.toSet()
        assertFalse(ScreenQa.canonicalPairKey("Sport", "खेल") in remSet)
        assertTrue(ScreenQa.canonicalPairKey("Musik", "संगीत") in remSet)
    }

    @Test
    fun v2914SocialReelsScrollAndGalleryHandoff() {
        // 1. User's exact Instagram Reels scroll (including typo "instragram")
        val igScroll = Local.parse("instragram per reels scroll karo", "hinglish")!!
            .getJSONArray("actions").getJSONObject(0)
        assertEquals("reel_scroll", igScroll.getString("type"))
        assertEquals("instagram", igScroll.getString("app"))
        assertEquals("down", igScroll.getString("dir"))
        assertEquals(false, igScroll.getBoolean("single"))

        // 2. YouTube Shorts scroll with custom interval
        val ytScroll = Local.parse("youtube par shorts scroll karo har 8 second", "hinglish")!!
            .getJSONArray("actions").getJSONObject(0)
        assertEquals("reel_scroll", ytScroll.getString("type"))
        assertEquals("youtube", ytScroll.getString("app"))
        assertEquals(8, ytScroll.getInt("interval_sec"))

        // 3. Single next reel & stop scroll
        val nextReel = Local.parse("next reel", "en")!!.getJSONArray("actions").getJSONObject(0)
        assertEquals("reel_scroll", nextReel.getString("type"))
        assertTrue(nextReel.getBoolean("single"))
        assertEquals("reel_scroll_stop", Local.parse("scroll band karo", "hinglish")!!.getJSONArray("actions").getJSONObject(0).getString("type"))

        // 4. Gallery video -> Instagram Reels & YouTube Shorts handoff (MUST NOT hijack into offline MP4 Creator Studio!)
        val igGal = Local.parse("video gallery se instragram per reels banao", "hinglish")!!
            .getJSONArray("actions").getJSONObject(0)
        assertEquals("share_video_to_app", igGal.getString("type"))
        assertEquals("instagram", igGal.getString("target"))

        val ytGal = Local.parse("gallery se latest video youtube par upload karo", "hinglish")!!
            .getJSONArray("actions").getJSONObject(0)
        assertEquals("share_video_to_app", ytGal.getString("type"))
        assertEquals("youtube", ytGal.getString("target"))
        assertTrue(ytGal.getBoolean("auto_latest"))

        // 5. Pure prompt-to-video creation STILL routes to CreatorStudioActivity
        val cs = Local.parse("video banao Morning motivation quote", "hinglish")!!
            .getJSONArray("actions").getJSONObject(0)
        assertEquals("creator_studio", cs.getString("type"))
    }

    @Test
    fun v2915TurboListeningVoiceFixAndFastRouting() {
        // 1. Misheard Hinglish & Hindi social commands normalize cleanly
        assertEquals("instagram per reels scroll karo", VoiceFix.normalize("instragram per rils स्क्रोल करो").lowercase().replace("करो", "karo").replace("पर", "per"))
        val normYt = VoiceFix.normalize("utube पर शॉर्ट्स गेलरी से अपलोड करो")
        assertTrue(normYt.contains("youtube", true))
        assertTrue(normYt.contains("shorts", true))
        assertTrue(normYt.contains("gallery", true))
        assertTrue(normYt.contains("upload", true))

        // Normalized Hindi/Hinglish phrase routes immediately to share_video_to_app
        val actYt = Local.parse(normYt, "hi")!!.getJSONArray("actions").getJSONObject(0)
        assertEquals("share_video_to_app", actYt.getString("type"))
        assertEquals("youtube", actYt.getString("target"))

        // 2. pickBestCandidate promotes domain-relevant command over irrelevant ASR rank 0
        val best = VoiceFix.pickBestCandidate(
            listOf("in star gram par real score karo", "instragram par rils scroll karo")
        )
        assertTrue(best.contains("instagram", true))
        assertTrue(best.contains("reels", true))
        assertTrue(best.contains("scroll", true))
    }

    @Test
    fun v2916AntigravityAgentLoopAndSurgicalEdit() {
        // 1. Surgical string replacement (exact match succeeds, missing match refuses safely)
        val (patched, ok1) = AgentTools.applyReplace("<h1>Hello</h1>\n<p>Old</p>", "<p>Old</p>", "<p>New</p>")
        assertTrue(ok1)
        assertEquals("<h1>Hello</h1>\n<p>New</p>", patched)
        val (unchanged, ok2) = AgentTools.applyReplace("<h1>Hello</h1>", "MISSING", "X")
        assertFalse(ok2)
        assertEquals("<h1>Hello</h1>", unchanged)

        // 2. AgentLoop ReAct step parser (markdown fences + tool_calls + done flag)
        val raw = """
            ```json
            {"thought":"Need to inspect workspace first","say":"Checking files","tool_calls":[{"type":"ws_list"},{"type":"ws_write","path":"index.html","content":"<h1>Hi</h1>"}],"done":false}
            ```
        """.trimIndent()
        val turn = AgentLoop.parseStepJson(raw)!!
        assertEquals("Need to inspect workspace first", turn.thought)
        assertEquals(2, turn.toolCalls.size)
        assertEquals("ws_list", turn.toolCalls[0].type)
        assertEquals("ws_write", turn.toolCalls[1].type)
        assertFalse(turn.done)

        // 3. Strict safety allowlist: only sandboxed/read tools auto-run!
        assertTrue(AgentLoop.isSafeAutoTool("ws_list"))
        assertTrue(AgentLoop.isSafeAutoTool("ws_replace"))
        assertTrue(AgentLoop.isSafeAutoTool("web_research"))
        assertTrue(AgentLoop.isSafeAutoTool("screen_read"))
        assertFalse(AgentLoop.isSafeAutoTool("sms"))
        assertFalse(AgentLoop.isSafeAutoTool("whatsapp"))
        assertFalse(AgentLoop.isSafeAutoTool("call"))
        assertFalse(AgentLoop.isSafeAutoTool("share_video_to_app"))

        // 4. Voice/text routing for autonomous loop & live HTML preview
        val ar = Local.parse("agent se calculator index.html banao", "hinglish")!!.getJSONArray("actions").getJSONObject(0)
        assertEquals("agent_run", ar.getString("type"))
        assertTrue(ar.getString("goal").contains("calculator", true))

        val pv = Local.parse("preview dikhao calculator.html", "hinglish")!!.getJSONArray("actions").getJSONObject(0)
        assertEquals("preview_html", pv.getString("type"))
        assertEquals("calculator.html", pv.getString("file"))
    }

    @Test
    fun v2917QwenDownloadAndLocalAiDiagnostics() {
        // 1. GGUF magic header check
        assertTrue(ModelDownloadManager.hasGgufMagic(byteArrayOf(0x47, 0x47, 0x55, 0x46, 0x03)))
        assertFalse(ModelDownloadManager.hasGgufMagic(byteArrayOf(0x3C, 0x68, 0x74, 0x6D)))
        assertFalse(ModelDownloadManager.hasGgufMagic(byteArrayOf(0x47, 0x47)))

        // 2. Cross-host & relative redirect resolution for HuggingFace signed CDN URLs
        assertTrue(ModelDownloadManager.isRedirectCode(302))
        assertTrue(ModelDownloadManager.isRedirectCode(307))
        assertFalse(ModelDownloadManager.isRedirectCode(200))
        assertEquals(
            "https://us.gcp.cdn.hf.co/xet-bridge-us/model.gguf?Expires=123",
            ModelDownloadManager.resolveRedirectUrl(
                "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/q.gguf",
                "https://us.gcp.cdn.hf.co/xet-bridge-us/model.gguf?Expires=123"
            )
        )
        assertEquals(
            "https://huggingface.co/api/resolve-cache/model.gguf",
            ModelDownloadManager.resolveRedirectUrl(
                "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/q.gguf",
                "/api/resolve-cache/model.gguf"
            )
        )

        // 3. Human-readable DownloadManager pause/fail explanations & byte formatting
        assertTrue(ModelDownloadManager.pausedReasonText(android.app.DownloadManager.PAUSED_QUEUED_FOR_WIFI).contains("Wi-Fi", true))
        assertTrue(ModelDownloadManager.pausedReasonText(android.app.DownloadManager.PAUSED_WAITING_FOR_NETWORK).contains("Network", true))
        assertTrue(ModelDownloadManager.failedReasonText(android.app.DownloadManager.ERROR_INSUFFICIENT_SPACE).contains("Storage", true))
        assertEquals("0 MB", ModelDownloadManager.formatBytes(0L))
        assertEquals("512 MB", ModelDownloadManager.formatBytes(512L * 1024L * 1024L))
        assertEquals("1.04 GB", ModelDownloadManager.formatBytes(ModelDownloadManager.EXPECTED_BYTES))

        // 4. Local AI load precondition checks (native missing, model missing, hard low RAM, warning RAM, ready)
        val noNative = ModelDownloadManager.evaluateLoadPreconditions(
            nativeReady = false, nativeError = "UnsatisfiedLinkError: missing", hasModelFile = true,
            availRamMb = 2500L, lowMemory = false, requestedCtx = 1536
        )
        assertTrue(noNative.missingNative)
        assertNotNull(noNative.hardBlock)
        assertTrue(noNative.hardBlock!!.contains("UnsatisfiedLinkError"))

        val noModel = ModelDownloadManager.evaluateLoadPreconditions(
            nativeReady = true, nativeError = "", hasModelFile = false,
            availRamMb = 2500L, lowMemory = false, requestedCtx = 1536
        )
        assertTrue(noModel.missingModel)
        assertNotNull(noModel.hardBlock)

        val hardLowRam = ModelDownloadManager.evaluateLoadPreconditions(
            nativeReady = true, nativeError = "", hasModelFile = true,
            availRamMb = 700L, lowMemory = false, requestedCtx = 1536
        )
        assertNotNull(hardLowRam.hardBlock)
        assertFalse(hardLowRam.missingModel)

        val warnRam = ModelDownloadManager.evaluateLoadPreconditions(
            nativeReady = true, nativeError = "", hasModelFile = true,
            availRamMb = 1250L, lowMemory = false, requestedCtx = 1536
        )
        assertNull(warnRam.hardBlock)
        assertNotNull(warnRam.warning)
        assertEquals(512, warnRam.recommendedCtx)

        val ready = ModelDownloadManager.evaluateLoadPreconditions(
            nativeReady = true, nativeError = "", hasModelFile = true,
            availRamMb = 2400L, lowMemory = false, requestedCtx = 1536
        )
        assertNull(ready.hardBlock)
        assertNull(ready.warning)
        assertEquals(1536, ready.recommendedCtx)
    }

    @Test
    fun v300MasterAiUpgrades() {
        // 1. VoiceGate Reel/Video Audio Guard & strict start-of-utterance wake prefix
        assertTrue(VoiceGate.shouldPauseBackgroundMic(isMusicActive = true, foregroundPkg = "", mediaGuardEnabled = true, commandMode = false, voiceMode = false))
        assertTrue(VoiceGate.shouldPauseBackgroundMic(isMusicActive = false, foregroundPkg = "com.instagram.android", mediaGuardEnabled = true, commandMode = false, voiceMode = false))
        assertFalse(VoiceGate.shouldPauseBackgroundMic(isMusicActive = true, foregroundPkg = "com.instagram.android", mediaGuardEnabled = true, commandMode = true, voiceMode = false))
        assertFalse(VoiceGate.shouldPauseBackgroundMic(isMusicActive = true, foregroundPkg = "com.instagram.android", mediaGuardEnabled = false, commandMode = false, voiceMode = false))

        val w1 = VoiceGate.evaluateUtterance("Hello Sarvesh, YouTube kholo", false, false, false, false)
        assertTrue(w1.accepted)
        assertEquals("YouTube kholo", w1.command)
        val w2 = VoiceGate.evaluateUtterance("hey service time kya hua", false, false, false, false)
        assertTrue(w2.accepted)
        val wMid = VoiceGate.evaluateUtterance("aaj doston hum milenge sarvesh se video mein", false, false, false, false)
        assertFalse(wMid.accepted)
        val wCust = VoiceGate.evaluateUtterance("customer service number batao", false, false, false, false)
        assertFalse(wCust.accepted)
        val wBare = VoiceGate.evaluateUtterance("Sarvesh", false, false, false, false)
        assertTrue(wBare.accepted && wBare.bareWake)
        val wNoise = VoiceGate.evaluateUtterance("hmm", false, false, false, true)
        assertFalse(wNoise.accepted)
        assertFalse(VoiceGate.shouldOpenFollowUp("Torch chalu kar di.", false, false))
        assertTrue(VoiceGate.shouldOpenFollowUp("Ravi ko message bhejun?", false, false))

        // 2. Local.kt misrouting guards (python != yt, install != insta, questions don't launch apps/settings/calls)
        assertTrue(Local.parse("python tutorial reel kya hai", "hinglish")?.optJSONArray("actions")?.optJSONObject(0)?.optString("type") != "reel_scroll")
        assertTrue(Local.parse("duolingo kya hai", "hinglish")?.optJSONArray("actions")?.optJSONObject(0)?.optString("type") != "streak_play")
        assertTrue(Local.parse("wifi slow kyun hai", "hinglish")?.optJSONArray("actions")?.optJSONObject(0)?.optString("type") != "settings")
        assertTrue(Local.parse("mujhe phone lena hai", "hinglish")?.optJSONArray("actions")?.optJSONObject(0)?.optString("type") != "call")
        assertTrue(Local.parse("kuch naya chalao", "hinglish")?.optJSONArray("actions")?.optJSONObject(0)?.optString("type") != "open_app")
        assertEquals("memory_dashboard", Local.parse("memory dashboard kholo", "hinglish")!!.getJSONArray("actions").getJSONObject(0).getString("type"))
        assertEquals("privacy_security", Local.parse("security audit karo", "hinglish")!!.getJSONArray("actions").getJSONObject(0).getString("type"))

        // 3. ModelRouter task complexity selection
        assertEquals(AiRouteTier.LOCAL_LLM, ModelRouter.decide("hi", NetworkUtils.MODE_OFFLINE, false, false, localLlmLoaded = true).primary)
        assertEquals(AiRouteTier.GEMINI_PRO, ModelRouter.decide("refactor kotlin architecture and review bug", NetworkUtils.MODE_AUTO, true, true, true).primary)
        assertEquals(AiRouteTier.GEMINI_LITE, ModelRouter.decide("good morning", NetworkUtils.MODE_AUTO, true, true, true).primary)
        assertEquals(AiRouteTier.VISION_GEMINI, ModelRouter.decide("what is this", NetworkUtils.MODE_AUTO, true, true, false, hasImage = true).primary)

        // 4. MemoryStore & ChatStore search + keyword-relevant retrieval
        val mems = listOf(
            MemoryItem("1", "User prefers dark theme UI", "preference", 100L),
            MemoryItem("2", "Working on Sarvesh Android Kotlin app", "project", 200L),
            MemoryItem("3", "Buy milk tonight", "note", 300L)
        )
        assertEquals(1, MemoryStore.searchItems(mems, "kotlin").size)
        assertEquals("2", MemoryStore.pickRelevantMemories(mems, "android kotlin build", 1).first().id)
        val chats = listOf(ChatEntry("u", "check upwork mail", false, 1L), ChatEntry("a", "battery is 80%", false, 2L))
        assertEquals(1, ChatStore.searchEntries(chats, "upwork").size)

        // 5. Workflows conditional automation evaluator
        assertTrue(Workflows.evaluateCondition("battery<30", 20, false, true, 12))
        assertFalse(Workflows.evaluateCondition("battery<30", 50, false, true, 12))
        assertTrue(Workflows.evaluateCondition("offline", 50, false, false, 12))
        assertTrue(Workflows.evaluateCondition("night", 50, false, true, 23))

        // 6. AgentTools code reviewer & GitHub repo normalizer
        val findings = AgentTools.reviewCodeSnippet("val u = \"http://bad.example\"\neval(x)\ncatch(e){}")
        assertTrue(findings.any { it.contains("http://") })
        assertTrue(findings.any { it.contains("eval/exec") })
        assertTrue(findings.any { it.contains("Empty catch") })
        assertEquals("octocat/Hello-World", AgentTools.normalizeGithubRepo("https://github.com/octocat/Hello-World.git"))
        assertNull(AgentTools.normalizeGithubRepo("not-a-repo"))

        // 7. SecurityAuditor risk scoring & SecureVault redaction
        val high = SecurityAuditor.scoreAppPermissions(
            "SketchyApp", "com.bad.app",
            listOf("android.permission.READ_SMS", "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.REQUEST_INSTALL_PACKAGES")
        )
        assertEquals("HIGH", high.riskLevel)
        assertTrue(high.riskScore >= 60)
        val low = SecurityAuditor.scoreAppPermissions("CleanCalc", "com.calc.app", emptyList())
        assertEquals("LOW", low.riskLevel)
        assertFalse(SecureVault.redactSecret("Key is AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz12", "AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz12").contains("AIza"))
    }
}
