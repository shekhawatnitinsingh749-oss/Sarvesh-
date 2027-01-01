package com.nitin.jarvis

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Brain {
    private const val BASE = GeminiModels.BASE_URL

    // Lamba jawab poora screen par dikhta hai, par bolne mein sirf shuru ke 1-2 vaakya
    fun spoken(s: String): String {
        val t = s.trim()
        if (t.length <= 220) return t
        val cut = t.take(220)
        val end = maxOf(cut.lastIndexOf('.'), cut.lastIndexOf('\u0964'), cut.lastIndexOf('?'), cut.lastIndexOf('!'))
        return if (end > 60) cut.substring(0, end + 1) else cut
    }

    // Unified offline-first router: Local commands/tools -> Local Qwen2.5 GGUF -> optional Gemini API -> honest offline reply
    fun respond(
        context: Context,
        hist: JSONArray,
        q: String,
        lang: String,
        imageB64: String = "",
        attachedFileText: String = "",
        err: (String) -> Unit
    ): JSONObject {
        val userName = MemoryStore.getUserName(context)
        val defaultChannel = context.getSharedPreferences("j", Context.MODE_PRIVATE)
            .getString("default_msg_channel", "whatsapp") ?: "whatsapp"
        if (imageB64.isBlank() && attachedFileText.isBlank()) {
            Local.parse(q, lang, userName, defaultMsgChannel = defaultChannel)?.let { return it }
        }

        val mode = NetworkUtils.brainMode(context)
        val online = NetworkUtils.isOnline(context)
        val key = SecureVault.getApiKey(context)
        val memSummary = listOf(MemoryStore.contextSummary(context, q), ContextTracker.summary(context))
            .filter { it.isNotBlank() }.joinToString(" | ").take(650)
        val effectiveQuery = if (attachedFileText.isNotBlank()) {
            "$q\n\n[Attached File Content]:\n${attachedFileText.take(4000)}"
        } else q

        fun tryLocalLlm(): JSONObject? {
            if (imageB64.isNotBlank()) return null
            val engine = LlamaCppEngine.shared ?: return null
            if (!engine.isLoaded) return null
            return try {
                val prompt = LlamaCppEngine.formatChatPrompt(effectiveQuery, lang, hist, memSummary)
                val out = runBlocking { engine.generate(prompt, 256) }
                if (out.isBlank()) null
                else JSONObject().put("say", out).put("local", true).put("source", "local_llm")
            } catch (e: Exception) {
                err("Local AI error: ${e.message ?: "unknown"}")
                null
            }
        }

        fun offlineFallback(): JSONObject {
            val hi = lang == "hi"
            if (imageB64.isNotBlank()) {
                val msg = if (hi) "फोटो ऑफलाइन अटैच हो गई है! फोटो के अंदर पढ़कर समझाने के लिए Settings में optional Gemini API key और इंटरनेट चालू करें। पोस्टर/लोगो बनाने के लिए Image Studio ऑफलाइन उपलब्ध है।"
                else "Photo offline attach ho gayi hai! Photo ke andar dekhkar explain karne ke liye Settings mein optional Gemini API key aur internet ON karein. Poster/logo offline Image Studio mein ban jata hai."
                return JSONObject().put("say", msg).put("local", true).put("source", "offline_fallback")
            }
            val hasModel = ModelDownloadManager.existingValidModel(context) != null
            val msg = if (hi) {
                if (hasModel) "यह सवाल मेरे ऑफलाइन कमांड में नहीं है। Settings में जाकर Load Local AI दबाएँ, ताकि फोन पर ही पूरा AI जवाब दे सके।"
                else "मैं अभी ऑफलाइन मोड (बिना API की) में हूँ। टॉर्च, कॉल, SMS, अलार्म, शेड्यूल, नोट्स, गणित, रूटीन, फाइल डेस्क और इमेज स्टूडियो तुरंत चलते हैं। पूरी बातचीत के लिए Settings से Qwen2.5 1.5B ऑफलाइन मॉडल लोड करें।"
            } else {
                if (hasModel) "Ye sawaal built-in offline commands mein nahi hai. Settings > Load Local AI dabao taaki Qwen2.5 phone par hi jawab de."
                else "Main abhi offline mode (bina API key) mein hoon. Torch, call, SMS, alarm, schedule, notes, math, PC routines, File Desk, Image Studio aur Job Helper turant chalte hain. Open chat ke liye Qwen2.5 1.5B local AI load karein."
            }
            return JSONObject().put("say", msg).put("local", true).put("source", "offline_fallback")
        }

        val route = ModelRouter.decide(
            query = effectiveQuery,
            brainMode = mode,
            online = online,
            hasApiKey = key.isNotBlank(),
            localLlmLoaded = LlamaCppEngine.isReady(),
            hasImage = imageB64.isNotBlank(),
            hasFile = attachedFileText.isNotBlank()
        )

        return when (route.primary) {
            AiRouteTier.LOCAL_LLM -> tryLocalLlm() ?: offlineFallback()
            AiRouteTier.OFFLINE_FALLBACK -> offlineFallback()
            AiRouteTier.GEMINI_LITE, AiRouteTier.GEMINI_PRO, AiRouteTier.VISION_GEMINI -> {
                val onlineAns = ask(key, hist, effectiveQuery, lang, memSummary, imageB64, err, route.preferredGeminiModel, route.maxOutputTokens)
                if (onlineAns.optBoolean("ok", true)) {
                    onlineAns.put("route", route.primary.name).put("route_reason", route.reason)
                } else {
                    tryLocalLlm() ?: onlineAns
                }
            }
        }
    }

    // Pehle se connection garam kar do, taaki pehla jawab jaldi aaye (sirf jab online mode + key ho)
    fun warm(keyRaw: String) {
        val key = keyRaw.filter { !it.isWhitespace() }
        if (key.isEmpty()) return
        try {
            val c = URL("$BASE/models?pageSize=1").openConnection() as HttpURLConnection
            c.connectTimeout = 4000; c.readTimeout = 4000
            c.setRequestProperty("x-goog-api-key", key)
            val rc = c.responseCode
            if (rc >= 0) c.disconnect()
        } catch (_: Exception) {}
    }

    fun check(keyRaw: String): String {
        val key = keyRaw.filter { !it.isWhitespace() }
        if (key.isEmpty()) return "\u26A0 Key box khali hai. Bina key ke bhi Offline Mode aur Local AI chalte hain."
        val sb = StringBuilder("\uD83D\uDD11 Key: ${key.take(6)}... (${key.length} akshar)")
        val odd = key.count { !(it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' || it == '.') }
        if (odd > 0) sb.append("\n\u26A0 $odd ajeeb akshar hain, key copy galat hui hai")
        try {
            val c = URL("$BASE/models").openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 20000
            c.setRequestProperty("x-goog-api-key", key)
            val code = c.responseCode
            sb.append("\nGemini server: $code")
            sb.append(
                if (code in 200..299) "\n\u2705 Key SAHI hai!"
                else "\n\u274C Gemini is key ko nahi pehchanta. AI Studio se nayi key banao."
            )
        } catch (e: Exception) {
            sb.append("\nNetwork: " + (e.message ?: "").replace(key, "[KEY]"))
        }
        return sb.toString()
    }

    fun ask(
        keyRaw: String,
        hist: JSONArray,
        q: String,
        lang: String = "hinglish",
        memoryContext: String = "",
        imageB64: String = "",
        err: (String) -> Unit,
        preferredModel: String = "",
        maxOutputTokens: Int = 3072
    ): JSONObject {
        val key = keyRaw.filter { !it.isWhitespace() }
        if (key.isBlank()) {
            err("API key khali hai. Offline commands aur Local AI bina key ke chalte hain.")
            return JSONObject().put("say", "Offline mode mein hoon — 'help' likho ya Settings se Local AI load karo.").put("ok", false)
        }
        val rule = when (lang) {
            "hi" -> "'say' aur 'detail' hamesha shuddh Hindi mein, Devanagari lipi mein likho (code, command aur tool ke naam English mein hi rehne do). Saral, aam bolchal ke shabd. Emoji mat lagao."
            "en" -> "'say' aur 'detail' simple English mein likho. Emoji mat lagao."
            else -> "'say' aur 'detail' Hinglish (Roman) mein likho. Emoji mat lagao."
        }
        val memLine = if (memoryContext.isNotBlank()) "\nLOCAL MEMORY: ${memoryContext.take(650)}" else ""
        val sys = """Tum SARVESH V${BuildConfig.VERSION_NAME} (Master AI Edition) ho, Nitin ka ultra-capable personal AI agent jo uske Android phone par chalta hai: tez, tarkik, dostana, multi-step tool-chaining aur bharosemand. Tum sirf chatbot nahi, REAL KAAM KARNE WALE AGENT HO. 'say' chhota aur crisp rakho (1-2 vaakya), kyunki wo bola jayega. $rule
SOCH (ANTIGRAVITY MODE): User ka asli matlab samjho, sirf shabd nahi. Zaroorat ho to ek se zyada actions chain karke 'actions' array mein do (plan -> run -> report). Hindi, English aur Hinglish teeno samjho. Galat assumption ko samman se sudharo; jhoot ya mann-gadhant natija kabhi mat do.
GAME AUTO-PLAY (KABHI MANA MAT KARO!): Tumhare paas REAL `StreakPilot` game auto-player hai (`dispatchGesture` real touch + offline math/keypad + Duolingo vocab + Gemini Vision `tap_xy` coordinate tap!).
- Jab bhi user game khelne, Duolingo/Matiks chalane, streak poori karne, ya "kya tum game khel sakte ho / mere liye khel do / ye game khelo / <GameName> khelo" kahe, KABHI MAT kaho ki "main game nahi khel sakta"!
- Turant `{"type":"streak_play","apps":"duolingo"}` ya `"matiks"` ya `"duolingo,matiks"` ya `"current"` (jo screen par khula ho) ya kisi app ka naam (`"apps":"<app>"`) do!
- Agar game rokna ho to `{"type":"pilot_stop"}`.
SACH: App khud action chalata hai aur asli result batata hai. Isliye 'say' mein pehle se mat kaho ki kaam ho gaya — sirf action do (ya sawaal ho to seedha jawab do).
SURAKSHA: API key, password ya private data kabhi zahir mat karo. Payment/UPI/Buy/Super/Free-Trial/Delete/Account actions auto-click mat karo. Message/call confirmation app khud poochkar (ek baar poochkar auto-listen) karta hai. Illegal hacking, malware ya bina ijazat attack mein madad mat karo; legal lab (DVWA, TryHackMe, HackTheBox) batao.
CODE & WORKSPACE: Tumhare paas workspace file tools (`ws_write`, `ws_replace` with auto-backup, `ws_read`, `ws_list`, `ws_grep`), safe terminal (`safe_cmd` incl. `review`, `restore`, `gh owner/repo`), live web research (`web_research`), webpage reader (`read_url`), aur task planner (`plan_goal`) hain! Coding madad mein existing project structure mat bigaado, aur kabhi mat kaho ki code test ho chuka hai jab tak run na hua ho.
SAHI NAAM: call / sms / whatsapp ke 'target' mein WAHI naam rakho jo user ne bola.
AAGE KA KAAM: Schedule ke liye {"type":"schedule","when":"YYYY-MM-DDTHH:MM","task":{"type":"sms|whatsapp|remind|streak_play",...,"repeat":"daily|weekly"}}. List: {"type":"list_tasks"}, clear: {"type":"clear_tasks"}.
Sirf JSON do, koi extra text nahi: {"say":"chhota bolne wala jawab","detail":"lamba explanation/steps/code (jab zaroorat ho)","actions":[...]}
ALL REAL ACTION TOOLS:
- Games & Screen: {"type":"streak_play","apps":"duolingo|matiks|duolingo,matiks|current|<gameName>"}, {"type":"pilot_stop"}, {"type":"reel_scroll","app":"instagram|youtube|current","dir":"down|up","interval_sec":5,"single":false}, {"type":"reel_scroll_stop"}, {"type":"share_video_to_app","target":"instagram|youtube","auto_latest":false}, {"type":"screen_qa","question":"...","tap_answer":true|false}, {"type":"task_box"}, {"type":"sidebar_on"}, {"type":"sidebar_off"}
- Antigravity Agent Tools: {"type":"agent_console"}, {"type":"agent_run","goal":"..."}, {"type":"preview_html","file":"index.html"}, {"type":"web_research","query":"..."}, {"type":"read_url","url":"https://..."}, {"type":"ws_write","path":"index.html","content":"..."}, {"type":"ws_replace","path":"index.html","old_text":"...","new_text":"..."}, {"type":"ws_read","path":"..."}, {"type":"ws_list"}, {"type":"ws_grep","query":"..."}, {"type":"safe_cmd","cmd":"ls|cat|grep|replace|restore|review|gh owner/repo|research|ver|battery|mem|net|streaks|plugins|vip|calc 2+2|help"}, {"type":"plan_goal","goal":"..."}
- Dashboards (v3.0): {"type":"memory_dashboard"}, {"type":"privacy_security"}
- Creator & Plugins: {"type":"creator_studio","tab":0|1|2,"prompt":"...","auto_run":true}, {"type":"generate_image","prompt":"...","kind":"poster|logo|wallpaper|banner","engine":"offline|nano_banana"}, {"type":"plugin_store"}, {"type":"file_desk"}
- Voice & Bluetooth: {"type":"voice_studio"}, {"type":"voice_preset","id":"deep_male|warm_classic|clear_hindi|news_anchor|calm_guide|energetic"}, {"type":"voice_pitch","delta":0.08|-0.08}, {"type":"bt_mic","enabled":true|false}
- VIP, Mail & Security: {"type":"vip_add","name":"..."}, {"type":"vip_remove","name":"..."}, {"type":"vip_list"}, {"type":"vip_reply","text":"..."}, {"type":"email_search","query":"upwork"}, {"type":"email_inbox"}, {"type":"jobs_inbox"}, {"type":"app_search","app":"...","query":"..."}, {"type":"daily_brief"}, {"type":"security_guard"}, {"type":"siren_on"}, {"type":"siren_off"}, {"type":"get_location"}, {"type":"human_look"}
- Core Phone: {"type":"open_app","name":"..."}, {"type":"call","target":"...","speaker":true}, {"type":"answer_call"}, {"type":"end_call"}, {"type":"sms","target":"...","text":"..."}, {"type":"whatsapp","target":"...","text":"..."}, {"type":"play_music","app":"spotify|ytmusic|jiosaavn","query":"..."}, {"type":"media","cmd":"play|pause|next|prev"}, {"type":"youtube_search","query":"..."}, {"type":"web_search","query":"..."}, {"type":"navigate","place":"..."}, {"type":"torch","on":true}, {"type":"volume","level":0-100}, {"type":"alarm","hour":7,"minute":30}, {"type":"timer","seconds":300}, {"type":"settings","page":"wifi|bluetooth|hotspot|location|airplane|sound|display|battery"}, {"type":"note_add","text":"..."}, {"type":"note_list"}, {"type":"note_delete","index":1}, {"type":"note_clear"}, {"type":"device_info"}, {"type":"battery"}, {"type":"time"}, {"type":"date"}, {"type":"screenshot"}, {"type":"lock"}, {"type":"back"}, {"type":"home"}, {"type":"recents"}, {"type":"notifications"}, {"type":"click","text":"..."}, {"type":"scroll","dir":"down|up"}, {"type":"type","text":"..."}, {"type":"run_routine","name":"morning|study|night|coding|<name>"}, {"type":"ai_handoff","app":"Claude|ChatGPT|Gemini","prompt":"...","watch":true}, {"type":"ai_reply","text":"..."}, {"type":"watch_current"}, {"type":"watch_stop"}, {"type":"away_mode","enabled":true|false}, {"type":"battery_alert","enabled":true,"percent":80}, {"type":"job_resume"}, {"type":"job_cover"}, {"type":"job_hr_msg"}, {"type":"self_setting","key":"lang|nickname|direct_send","value":"..."}
Samay: ${java.util.Date()}$memLine"""

        val items = ArrayList<JSONObject>()
        val st = maxOf(0, hist.length() - 8)
        for (i in st until hist.length()) {
            val h = hist.optJSONObject(i) ?: continue
            val txt = h.optString("content")
            if (txt.isBlank()) continue
            val role = if (h.optString("role") == "assistant") "model" else "user"
            items.add(JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", txt))))
        }
        while (items.isNotEmpty() && items[0].optString("role") == "model") items.removeAt(0)
        val userParts = JSONArray().put(JSONObject().put("text", q.ifBlank { "Is photo ko dekhkar batao kya hai." }))
        if (imageB64.isNotBlank()) {
            userParts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().put("mimeType", "image/jpeg").put("data", imageB64)
                )
            )
        }
        items.add(JSONObject().put("role", "user").put("parts", userParts))
        val contents = JSONArray(); items.forEach { contents.put(it) }

        val errs = StringBuilder()
        var saw404 = false
        val attempted = HashSet<String>()
        var authFailed = false

        fun tryModelChat(m: String, first: Boolean): JSONObject? {
            attempted.add(m)
            for (attempt in 0..1) {
                try {
                    val gc = JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", maxOutputTokens.coerceIn(512, 4096))
                    GeminiModels.applyThinkingConfig(gc, m)
                    val body = JSONObject()
                        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
                        .put("contents", contents)
                        .put("generationConfig", gc)
                    val c = URL("${GeminiModels.BASE_URL}/models/$m:generateContent").openConnection() as HttpURLConnection
                    c.requestMethod = "POST"; c.doOutput = true
                    c.connectTimeout = if (first) 3200 else 4800
                    c.readTimeout = if (first) 8500 else 12500
                    c.setRequestProperty("x-goog-api-key", key)
                    c.setRequestProperty("content-type", "application/json")
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                    val code = c.responseCode
                    val resp = (if (code < 300) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
                    c.disconnect()
                    if (code < 300) {
                        val txt = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                            ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text") ?: ""
                        if (txt.isBlank()) { errs.append("$m: khali jawab; "); break }
                        GeminiModels.rememberSuccess(key, m)
                        val s = txt.indexOf('{'); val e = txt.lastIndexOf('}')
                        val out = if (s >= 0 && e > s) JSONObject(txt.substring(s, e + 1)) else JSONObject().put("say", txt)
                        return out.put("ok", true).put("source", "gemini").put("model_used", m)
                    }
                    errs.append(GeminiModels.summarizeApiError(code, resp, key, m)).append("; ")
                    if (code == 404) saw404 = true
                    if (code == 400 || code == 401 || code == 403) {
                        authFailed = true
                        err(SecureVault.redactSecret(errs.toString(), key).take(300))
                        return JSONObject().put("say", "API key galat ya restricted lag rahi hai — offline commands phir bhi chal rahe hain.").put("ok", false)
                    }
                    if (code == 503 || code == 429) {
                        if (attempt == 0 && !first) { Thread.sleep(800); continue }
                    }
                    break
                } catch (e: Exception) {
                    errs.append("$m: ${e.javaClass.simpleName}; ")
                    break
                }
            }
            return null
        }

        val baseCands = GeminiModels.getCandidates(key)
        val cands = (if (preferredModel.isNotBlank()) listOf(preferredModel) + baseCands else baseCands)
            .distinct().take(4)
        for ((idx, m) in cands.withIndex()) {
            tryModelChat(m, idx == 0)?.let { return it }
            if (authFailed) break
        }
        if (!authFailed && saw404) {
            for (m in GeminiModels.discoverModels(key).filter { it !in attempted }.take(2)) {
                tryModelChat(m, false)?.let { return it }
                if (authFailed) break
            }
        }
        err(SecureVault.redactSecret(errs.toString(), key).take(300))
        return JSONObject().put("say", "Online AI se jawab nahi mila — offline mode chal raha hai.").put("ok", false)
    }
}
