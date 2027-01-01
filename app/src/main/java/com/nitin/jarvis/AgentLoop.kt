package com.nitin.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class AgentToolCall(val type: String, val args: JSONObject)

data class AgentTurn(
    val thought: String,
    val say: String,
    val toolCalls: List<AgentToolCall>,
    val done: Boolean
)

data class AgentStepEvent(
    val step: Int,
    val maxSteps: Int,
    val kind: String, // plan | think | tool | observe | done | error | stopped
    val message: String
)

// True Antigravity-style Multi-Step Autonomous Loop (Sarvesh v2.9.16):
// Think -> Call Safe Tools -> Observe Real Output -> Surgically Edit/Verify -> Done!
// Strict safety: ONLY sandboxed workspace, read-only web/screen, and planner tools auto-run.
// Never auto-sends SMS/WhatsApp/Email, places calls, posts publicly, or touches payments.
object AgentLoop {
    const val DEFAULT_MAX_STEPS = 5

    private val SAFE_AUTO_TOOLS = setOf(
        "ws_list", "ws_read", "ws_write", "ws_replace", "ws_grep",
        "web_research", "read_url", "safe_cmd", "plan_goal", "screen_read"
    )

    private const val PREF_HIST = "sarvesh_agent_history"
    private const val KEY_HIST = "runs"

    @Volatile private var cancelFlag = false
    @Volatile private var pauseFlag = false
    @Volatile var isRunning: Boolean = false
        private set
    @Volatile var isPaused: Boolean = false
        private set

    fun requestStop() {
        cancelFlag = true
        pauseFlag = false
        isPaused = false
    }

    fun setPaused(paused: Boolean) {
        pauseFlag = paused
        isPaused = paused
    }

    fun saveRunHistory(c: Context, goal: String, status: String, steps: Int, summary: String) {
        val sp = c.getSharedPreferences(PREF_HIST, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_HIST, "[]")) } catch (_: Exception) { JSONArray() }
        arr.put(
            JSONObject()
                .put("g", goal.take(120))
                .put("st", status)
                .put("n", steps)
                .put("sum", summary.take(220))
                .put("ts", System.currentTimeMillis())
        )
        while (arr.length() > 30) arr.remove(0)
        sp.edit().putString(KEY_HIST, arr.toString()).apply()
    }

    fun loadRunHistory(c: Context): List<String> {
        val arr = try { JSONArray(c.getSharedPreferences(PREF_HIST, Context.MODE_PRIVATE).getString(KEY_HIST, "[]")) } catch (_: Exception) { JSONArray() }
        val df = java.text.SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH)
        val out = ArrayList<String>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val t = df.format(java.util.Date(o.optLong("ts", 0L)))
            out.add("[${o.optString("st").uppercase(Locale.ROOT)} • ${o.optInt("n")} steps • $t] ${o.optString("g")}\n${o.optString("sum")}")
        }
        return out
    }

    // Pure JVM-testable safety allowlist for autonomous execution
    fun isSafeAutoTool(typeRaw: String): Boolean {
        val t = typeRaw.trim().lowercase(Locale.ROOT)
        return t in SAFE_AUTO_TOOLS
    }

    // Pure JVM-testable parser for one ReAct step JSON emitted by Gemini
    fun parseStepJson(rawTxt: String): AgentTurn? {
        val cleaned = rawTxt.replace("```json", "", ignoreCase = true).replace("```", "").trim()
        val s = cleaned.indexOf('{')
        val e = cleaned.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try {
            val o = JSONObject(cleaned.substring(s, e + 1))
            val thought = o.optString("thought").trim()
            val say = o.optString("say").trim()
            val done = o.optBoolean("done", false)
            val calls = ArrayList<AgentToolCall>()
            val arr = o.optJSONArray("tool_calls") ?: o.optJSONArray("actions")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val tp = item.optString("type").trim().lowercase(Locale.ROOT)
                    if (tp.isNotBlank()) calls.add(AgentToolCall(tp, item))
                }
            }
            AgentTurn(thought, say, calls, done || calls.isEmpty())
        } catch (_: Exception) {
            null
        }
    }

    private fun buildSystemPrompt(lang: String): String {
        val langRule = when (lang) {
            "hi" -> "Final 'say' सरल हिंदी (Devanagari) में लिखो।"
            "en" -> "Write final 'say' in concise clear English."
            else -> "Final 'say' simple Hinglish mein likho."
        }
        return """Tum SARVESH AUTONOMOUS AGENT (v${BuildConfig.VERSION_NAME}, Antigravity Loop) ho.
Tum step-by-step kaam karte ho: Think -> Tool Call -> Observe Output -> Fix/Verify -> Done.
$langRule
SAFE TOOLS (SIRF yahi auto-run honge):
- {"type":"ws_list"}
- {"type":"ws_read","path":"app.html"}
- {"type":"ws_write","path":"index.html","content":"<!doctype html>..."}
- {"type":"ws_replace","path":"index.html","old_text":"exact old snippet","new_text":"exact new snippet"}
- {"type":"ws_grep","query":"word"}
- {"type":"web_research","query":"topic"}
- {"type":"read_url","url":"https://..."}
- {"type":"safe_cmd","cmd":"ls|mem|battery|net|streaks|calc 2+2|date|help"}
- {"type":"plan_goal","goal":"..."}
- {"type":"screen_read"}

RULES:
- Ek step mein 1 se 3 tool_calls do. Jab HTML app/game/website banana ho to complete self-contained HTML+CSS+JS file 'index.html' (ya requested filename) ws_write se banao, phir zaroorat ho to ws_read/ws_grep se verify karo!
- File edit karna ho to poori file dubara likhne ki jagah 'ws_replace' prefer karo.
- Kabhi jhoot mat bolo — tool ka asli Observation dekhkar hi agla step decide karo.
- SMS, WhatsApp, Call, Payment, UPI, Delete, ya Social Post tool mat maango.
- SIRF valid JSON return karo:
{"thought":"short reasoning","say":"short progress or final summary","tool_calls":[...],"done":false}"""
    }

    private fun executeSafeTool(c: Context, call: AgentToolCall): String {
        if (!isSafeAutoTool(call.type)) {
            return "BLOCKED: '${call.type}' autonomous loop mein allowed nahi hai (user confirmation zaroori)."
        }
        return try {
            when (call.type) {
                "ws_list" -> {
                    val files = AgentTools.wsList(c)
                    if (files.isEmpty()) "(workspace empty)"
                    else files.joinToString("\n") { "${it.name} (${it.length()} B)" }
                }
                "ws_read" -> {
                    val p = call.args.optString("path").ifBlank { call.args.optString("file") }
                    AgentTools.wsRead(c, p)?.take(3500) ?: "File not found: $p"
                }
                "ws_write" -> {
                    val p = call.args.optString("path").ifBlank { call.args.optString("file", "note.txt") }
                    val content = call.args.optString("content")
                    val f = AgentTools.wsWrite(c, p, content)
                    "OK: wrote ${f.length()} bytes to ${f.name}"
                }
                "ws_replace" -> {
                    val p = call.args.optString("path").ifBlank { call.args.optString("file") }
                    val oldTxt = call.args.optString("old_text").ifBlank { call.args.optString("old") }
                    val newTxt = call.args.optString("new_text").ifBlank { call.args.optString("new") }
                    AgentTools.wsReplace(c, p, oldTxt, newTxt)
                }
                "ws_grep" -> {
                    val q = call.args.optString("query")
                    val hits = AgentTools.wsGrep(c, q)
                    if (hits.isEmpty()) "No matches for '$q'" else hits.joinToString("\n")
                }
                "web_research" -> {
                    val q = call.args.optString("query")
                    val (say, det) = AgentTools.webSearchLive(c, q)
                    (det.ifBlank { say }).take(1400)
                }
                "read_url" -> {
                    val u = call.args.optString("url")
                    val (say, det) = AgentTools.fetchUrlReadable(c, u)
                    (det.ifBlank { say }).take(1400)
                }
                "safe_cmd" -> AgentTools.runSafeCmd(c, call.args.optString("cmd")).take(1200)
                "plan_goal" -> {
                    val g = call.args.optString("goal")
                    val steps = AgentTools.buildPlanSteps(g)
                    AgentTools.savePlan(c, g, steps)
                    "Plan saved (${steps.size} steps): " + steps.joinToString(" | ") { it.title }
                }
                "screen_read" -> {
                    val acc = JarvisAccessibility.inst
                    if (acc == null) "Accessibility OFF — screen text unavailable."
                    else {
                        val d = acc.collectScreenDump(emptySet())
                        if (d == null) "Screen dump empty."
                        else "App: ${d.pkg}\nLines: ${d.lines.take(20).joinToString(" | ")}\nClicks: ${d.clickables.take(15).joinToString(" | ")}"
                    }
                }
                else -> "Unsupported safe tool."
            }
        } catch (e: Exception) {
            "Tool error (${call.type}): ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun callGeminiStep(key: String, sys: String, contents: JSONArray): Pair<String?, String> {
        var lastErr = "No Gemini response"
        var saw404 = false
        val attempted = HashSet<String>()

        fun tryModel(model: String): String? {
            attempted.add(model)
            return try {
                val gc = JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("maxOutputTokens", 2048)
                GeminiModels.applyThinkingConfig(gc, model)
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
                    .put("contents", contents)
                    .put("generationConfig", gc)
                val conn = URL("${GeminiModels.BASE_URL}/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 4000
                conn.readTimeout = 16000
                conn.setRequestProperty("x-goog-api-key", key)
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                val resp = (if (code < 300) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                conn.disconnect()
                if (code in 200..299) {
                    val txt = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")?.trim().orEmpty()
                    if (txt.isNotBlank()) {
                        GeminiModels.rememberSuccess(key, model)
                        return txt
                    }
                    lastErr = "Empty response ($model)"
                } else {
                    lastErr = GeminiModels.summarizeApiError(code, resp, key, model)
                    if (code == 404) saw404 = true
                }
                null
            } catch (e: Exception) {
                lastErr = "Net err: ${(e.message ?: e.javaClass.simpleName).take(40)}"
                null
            }
        }

        for (m in GeminiModels.getCandidates(key).take(3)) {
            tryModel(m)?.let { return it to m }
        }
        if (saw404) {
            for (m in GeminiModels.discoverModels(key).filter { it !in attempted }.take(2)) {
                tryModel(m)?.let { return it to m }
            }
        }
        return null to lastErr
    }

    // Runs blocking on caller's background thread; emits real live progress events.
    fun runGoal(
        c: Context,
        goalRaw: String,
        lang: String = "hinglish",
        maxSteps: Int = DEFAULT_MAX_STEPS,
        onEvent: (AgentStepEvent) -> Unit
    ): String {
        val goal = goalRaw.trim()
        if (goal.isBlank()) {
            onEvent(AgentStepEvent(0, maxSteps, "error", "Goal khali hai."))
            return "Goal khali hai."
        }
        cancelFlag = false
        isRunning = true
        try {
            val planSteps = AgentTools.buildPlanSteps(goal).toMutableList()
            AgentTools.savePlan(c, goal, planSteps)
            onEvent(AgentStepEvent(0, maxSteps, "plan", "Plan (${planSteps.size} steps): $goal"))

            val key = SecureVault.getApiKey(c)
            val canOnline = NetworkUtils.brainMode(c) != NetworkUtils.MODE_OFFLINE &&
                NetworkUtils.isOnline(c) && key.isNotBlank()

            if (!canOnline) {
                // Honest offline fallback: run safe matching workspace/device tools + save plan!
                val low = goal.lowercase(Locale.ROOT)
                val obs = ArrayList<String>()
                obs.add(AgentTools.runSafeCmd(c, "ls"))
                if (low.contains("battery") || low.contains("charge")) obs.add(AgentTools.runSafeCmd(c, "battery"))
                if (low.contains("ram") || low.contains("mem") || low.contains("storage")) obs.add(AgentTools.runSafeCmd(c, "mem"))
                if (low.contains("streak") || low.contains("duo") || low.contains("matiks")) obs.add(AgentTools.runSafeCmd(c, "streaks"))
                if (low.contains("calculator") || low.contains("calc")) {
                    val f = AgentTools.wsWrite(c, "calculator.html", STARTER_CALC_HTML)
                    obs.add("Built starter app: ${f.name} (${f.length()} B) — tap Preview HTML!")
                }
                val summary = if (lang == "hi") {
                    "ऑफ़लाइन मोड: '${goal}' का प्लान बन गया और लोकल जाँच पूरी हुई। पूरा बहु-चरणीय AI कोड/रिसर्च लूप चलाने के लिए Gemini API key और इंटरनेट चालू करें।"
                } else {
                    "Offline mode: '$goal' ka plan aur safe local checks poore hue. Full multi-step autonomous AI loop ke liye Gemini key + internet chahiye."
                }
                saveRunHistory(c, goal, "offline", 1, summary)
                onEvent(AgentStepEvent(1, maxSteps, "observe", obs.joinToString("\n")))
                onEvent(AgentStepEvent(1, maxSteps, "done", summary))
                return summary
            }

            val sys = buildSystemPrompt(lang)
            val contents = JSONArray().put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", "GOAL: $goal\nWorkspace files right now:\n${AgentTools.runSafeCmd(c, "ls")}")))
            )

            var finalSummary: String
            var executedSteps = 0
            for (step in 1..maxSteps) {
                while (pauseFlag && !cancelFlag) {
                    onEvent(AgentStepEvent(step, maxSteps, "think", "Paused — Resume dabao..."))
                    try { Thread.sleep(600L) } catch (_: InterruptedException) { break }
                }
                if (cancelFlag) {
                    val stopMsg = if (lang == "hi") "एजेंट लूप रोक दिया गया।" else "Agent loop stopped."
                    saveRunHistory(c, goal, "stopped", executedSteps, stopMsg)
                    onEvent(AgentStepEvent(step, maxSteps, "stopped", stopMsg))
                    return stopMsg
                }
                executedSteps = step
                onEvent(AgentStepEvent(step, maxSteps, "think", "Soch raha hoon… ($step/$maxSteps)"))
                var (rawReply, meta) = callGeminiStep(key, sys, contents)
                if (rawReply == null && !cancelFlag) {
                    // Single transient error recovery retry
                    onEvent(AgentStepEvent(step, maxSteps, "think", "Transient error — retrying step $step…"))
                    try { Thread.sleep(900L) } catch (_: InterruptedException) {}
                    val retry = callGeminiStep(key, sys, contents)
                    rawReply = retry.first; meta = retry.second
                }
                if (rawReply == null) {
                    val errMsg = "AI error: ${SecureVault.redactSecret(meta, key)}"
                    saveRunHistory(c, goal, "error", executedSteps, errMsg)
                    onEvent(AgentStepEvent(step, maxSteps, "error", errMsg))
                    return errMsg
                }
                val turn = parseStepJson(rawReply)
                if (turn == null) {
                    val cleanTxt = rawReply.take(400)
                    saveRunHistory(c, goal, "done", executedSteps, cleanTxt)
                    onEvent(AgentStepEvent(step, maxSteps, "done", cleanTxt))
                    return cleanTxt
                }
                if (turn.thought.isNotBlank()) {
                    onEvent(AgentStepEvent(step, maxSteps, "think", "[${meta}] ${turn.thought.take(180)}"))
                }
                contents.put(
                    JSONObject()
                        .put("role", "model")
                        .put("parts", JSONArray().put(JSONObject().put("text", rawReply)))
                )

                if (turn.toolCalls.isEmpty() || (turn.done && turn.toolCalls.isEmpty())) {
                    finalSummary = turn.say.ifBlank { turn.thought }.ifBlank { "Task complete!" }
                    markAllDone(c, goal, planSteps)
                    saveRunHistory(c, goal, "done", executedSteps, finalSummary)
                    onEvent(AgentStepEvent(step, maxSteps, "done", finalSummary))
                    return finalSummary
                }

                val obsSb = StringBuilder()
                for (tc in turn.toolCalls.take(3)) {
                    if (cancelFlag) break
                    val label = "${tc.type}(${tc.args.optString("path").ifBlank { tc.args.optString("query").ifBlank { tc.args.optString("cmd").ifBlank { tc.args.optString("url") } } }.take(40)})"
                    onEvent(AgentStepEvent(step, maxSteps, "tool", "→ $label"))
                    val out = executeSafeTool(c, tc)
                    obsSb.appendLine("[$label]:\n$out")
                    onEvent(AgentStepEvent(step, maxSteps, "observe", out.take(260)))
                }

                // Mark next plan step done as real progress happens
                val pIdx = (step - 1).coerceIn(0, (planSteps.size - 1).coerceAtLeast(0))
                if (planSteps.isNotEmpty()) {
                    planSteps[pIdx] = planSteps[pIdx].copy(status = "done")
                    if (pIdx + 1 < planSteps.size && planSteps[pIdx + 1].status == "pending") {
                        planSteps[pIdx + 1] = planSteps[pIdx + 1].copy(status = "running")
                    }
                    AgentTools.savePlan(c, goal, planSteps)
                }

                if (turn.done) {
                    finalSummary = turn.say.ifBlank { "Done!" }
                    markAllDone(c, goal, planSteps)
                    saveRunHistory(c, goal, "done", executedSteps, finalSummary)
                    onEvent(AgentStepEvent(step, maxSteps, "done", finalSummary))
                    return finalSummary
                }

                contents.put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", "OBSERVATION (Step $step):\n${obsSb.toString().take(4500)}")))
                )
            }
            finalSummary = if (lang == "hi") "अधिकतम $maxSteps चरण पूरे हुए। नतीजे लॉग और वर्कस्पेस में सेव हैं।"
            else "$maxSteps steps poore hue. Results terminal log aur workspace mein save hain."
            saveRunHistory(c, goal, "done", maxSteps, finalSummary)
            onEvent(AgentStepEvent(maxSteps, maxSteps, "done", finalSummary))
            return finalSummary
        } finally {
            isRunning = false
            pauseFlag = false
            isPaused = false
        }
    }

    private fun markAllDone(c: Context, goal: String, list: MutableList<AgentPlanStep>) {
        if (list.isEmpty()) return
        for (i in list.indices) list[i] = list[i].copy(status = "done")
        AgentTools.savePlan(c, goal, list)
    }

    private val STARTER_CALC_HTML = """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Sarvesh Calculator</title>
<style>
body{margin:0;font-family:sans-serif;background:#0c1017;color:#fff;display:flex;align-items:center;justify-content:center;min-height:100vh}
.calc{width:300px;background:#151c28;padding:16px;border-radius:20px;box-shadow:0 10px 30px #0008}
#d{width:100%;box-sizing:border-box;font-size:28px;text-align:right;padding:12px;border:none;border-radius:12px;background:#070a10;color:#6ee7b7;margin-bottom:12px}
.g{display:grid;grid-template-columns:repeat(4,1fr);gap:8px}
button{padding:16px;font-size:18px;border:none;border-radius:12px;background:#243044;color:#fff;font-weight:bold}
.op{background:#2563eb}.eq{background:#10b981;grid-column:span 2}.cl{background:#be123c;grid-column:span 2}
</style></head><body><div class="calc"><input id="d" readonly value="0"><div class="g">
<button class="cl" onclick="d.value='0'">C</button><button class="op" onclick="add('/')">÷</button><button class="op" onclick="add('*')">×</button>
<button onclick="add('7')">7</button><button onclick="add('8')">8</button><button onclick="add('9')">9</button><button class="op" onclick="add('-')">−</button>
<button onclick="add('4')">4</button><button onclick="add('5')">5</button><button onclick="add('6')">6</button><button class="op" onclick="add('+')">+</button>
<button onclick="add('1')">1</button><button onclick="add('2')">2</button><button onclick="add('3')">3</button><button onclick="add('.')">.</button>
<button onclick="add('0')" style="grid-column:span 2">0</button><button class="eq" onclick="go()">=</button>
</div></div><script>
const d=document.getElementById('d');
function add(x){d.value=d.value==='0'&&x!=='.'?x:d.value+x}
function go(){try{if(/^[0-9+\-*/.() ]+$/.test(d.value))d.value=String(Function('return '+d.value)())}catch(e){d.value='Err'}}
</script></body></html>"""
}
