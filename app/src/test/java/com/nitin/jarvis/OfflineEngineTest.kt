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
        assertEquals("read_screen", read.getJSONArray("actions").getJSONObject(0).getString("type"))

        val tapNext = Local.parse("next dabao", "hinglish")!!
        assertEquals("click", tapNext.getJSONArray("actions").getJSONObject(0).getString("type"))

        assertTrue(JarvisAccessibility.isBlockedSensitiveClick("Pay Now ₹500"))
        assertTrue(JarvisAccessibility.isBlockedSensitiveClick("Confirm UPI Transfer"))
        assertTrue(JarvisAccessibility.isBlockedSensitiveClick("Delete Account"))
        assertFalse(JarvisAccessibility.isBlockedSensitiveClick("Next"))
    }
}
