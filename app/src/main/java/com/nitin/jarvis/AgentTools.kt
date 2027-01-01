package com.nitin.jarvis

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AgentPlanStep(val title: String, val status: String) // pending | done | running

// Antigravity-style Pocket Tool Suite for Sarvesh V2.9.9:
// - Live Web Research (DuckDuckGo Instant Answer + Wikipedia summary, free, 0 API key)
// - Safe HTTPS URL Reader (strips scripts/styles/HTML cleanly)
// - Sandboxed Workspace File Tools (list, read, write, delete, regex/text grep)
// - Safe Built-in Mini-Terminal (zero shell injection / zero root)
// - Persistent Multi-Step Goal Planner / Checklist
object AgentTools {
    private const val PREF_PLAN = "sarvesh_agent_plan"
    private const val KEY_STEPS = "steps"
    private const val KEY_GOAL = "goal"

    fun workspaceDir(c: Context): File {
        val dir = File(c.filesDir, "workspace")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    // Pure JVM-testable safe filename normalizer (blocks path traversal like '../' or leading '/')
    fun safeFileName(raw: String): String {
        val cleaned = raw.trim()
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('.')
        return if (cleaned.length < 1 || cleaned == "." || cleaned == "..") "note.txt" else cleaned.take(60)
    }

    // Pure JVM-testable HTTPS URL safety check
    fun isSafeHttpsUrl(raw: String): Boolean {
        val s = raw.trim().lowercase(Locale.ROOT)
        if (!s.startsWith("https://")) return false
        val host = s.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore(':')
        if (host.isBlank() || host == "localhost" || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) {
            return false
        }
        return host.contains('.')
    }

    // Pure JVM-testable HTML -> readable plain text extractor
    fun stripHtml(html: String): Pair<String, String> {
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        val body = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return title.take(120) to body.take(1800)
    }

    // Pure JVM-testable workspace grep across map of filename -> text
    fun grepLines(files: Map<String, String>, query: String, maxHits: Int = 25): List<String> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<String>()
        for ((name, content) in files) {
            val lines = content.lines()
            for ((idx, line) in lines.withIndex()) {
                if (line.lowercase(Locale.ROOT).contains(q)) {
                    hits.add("$name:${idx + 1}: ${line.trim().take(100)}")
                    if (hits.size >= maxHits) return hits
                }
            }
        }
        return hits
    }

    // Pure JVM-testable goal planner (breaks any task into structured Antigravity steps)
    fun buildPlanSteps(goalRaw: String): List<AgentPlanStep> {
        val g = goalRaw.trim().ifBlank { "New Task" }
        val l = g.lowercase(Locale.ROOT)
        val titles = when {
            l.contains("game") || l.contains("app") || l.contains("website") || l.contains("html") -> listOf(
                "Requirements aur scope clear karo: $g",
                "Workspace mein base file create karo (index.html / code)",
                "Core features & UI add karo",
                "File Desk sandbox mein run & check karo",
                "Polish karke final version save/share karo"
            )
            l.contains("study") || l.contains("exam") || l.contains("padhai") || l.contains("learn") -> listOf(
                "Topic breakdown & notes banao: $g",
                "Web research se verified summary nikalo",
                "25 min Focus Macro timer chalao",
                "Quick self-quiz / revision note save karo"
            )
            l.contains("job") || l.contains("resume") || l.contains("mail") || l.contains("upwork") -> listOf(
                "Job profile & target skills update karo",
                "Resume aur Cover Letter generate karo",
                "Upwork / Apna / WorkIndia alerts check karo",
                "HR cold message customize karke bhejo"
            )
            else -> listOf(
                "Goal samjho: $g",
                "Zaroori info research / collect karo",
                "First action execute karo",
                "Result check karke save/share karo"
            )
        }
        return titles.mapIndexed { idx, t -> AgentPlanStep(t, if (idx == 0) "running" else "pending") }
    }

    fun savePlan(c: Context, goal: String, steps: List<AgentPlanStep>) {
        val arr = JSONArray()
        for (s in steps) arr.put(JSONObject().put("t", s.title).put("s", s.status))
        c.getSharedPreferences(PREF_PLAN, Context.MODE_PRIVATE).edit()
            .putString(KEY_GOAL, goal)
            .putString(KEY_STEPS, arr.toString())
            .apply()
    }

    fun loadPlan(c: Context): Pair<String, List<AgentPlanStep>> {
        val sp = c.getSharedPreferences(PREF_PLAN, Context.MODE_PRIVATE)
        val goal = sp.getString(KEY_GOAL, "").orEmpty()
        val raw = sp.getString(KEY_STEPS, "[]") ?: "[]"
        val out = ArrayList<AgentPlanStep>()
        val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(AgentPlanStep(o.optString("t"), o.optString("s", "pending")))
        }
        return goal to out
    }

    fun toggleStep(c: Context, idx: Int) {
        val (goal, list) = loadPlan(c)
        if (idx !in list.indices) return
        val next = list.mapIndexed { i, s ->
            if (i == idx) s.copy(status = if (s.status == "done") "pending" else "done") else s
        }
        savePlan(c, goal, next)
    }

    private fun backupDir(c: Context): File {
        val dir = File(workspaceDir(c), ".backups")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun saveBackupIfExists(c: Context, f: File) {
        if (f.exists() && f.isFile && f.length() <= 512_000L) {
            try {
                f.copyTo(File(backupDir(c), "${f.name}.bak"), overwrite = true)
            } catch (_: Exception) {}
        }
    }

    fun wsRestoreBackup(c: Context, nameRaw: String): String {
        val safe = safeFileName(nameRaw)
        val bak = File(backupDir(c), "$safe.bak")
        if (!bak.exists()) return "No backup found for $safe"
        val target = File(workspaceDir(c), safe)
        return try {
            bak.copyTo(target, overwrite = true)
            "Restored $safe from backup (${target.length()} B)"
        } catch (e: Exception) {
            "Restore error: ${e.message ?: "failed"}"
        }
    }

    fun wsWrite(c: Context, nameRaw: String, content: String): File {
        val f = File(workspaceDir(c), safeFileName(nameRaw))
        saveBackupIfExists(c, f)
        f.writeText(content)
        return f
    }

    fun wsRead(c: Context, nameRaw: String): String? {
        val f = File(workspaceDir(c), safeFileName(nameRaw))
        return if (f.exists() && f.isFile) f.readText().take(8000) else null
    }

    // Pure JVM-testable surgical string replacement (prefers exact match, refuses missing match)
    fun applyReplace(content: String, oldText: String, newText: String): Pair<String, Boolean> {
        if (oldText.isEmpty()) return content to false
        val idx = content.indexOf(oldText)
        if (idx < 0) return content to false
        return (content.substring(0, idx) + newText + content.substring(idx + oldText.length)) to true
    }

    fun wsReplace(c: Context, nameRaw: String, oldText: String, newText: String): String {
        val safe = safeFileName(nameRaw)
        val f = File(workspaceDir(c), safe)
        if (!f.exists() || !f.isFile) return "File not found: $safe"
        val orig = f.readText()
        val (updated, ok) = applyReplace(orig, oldText, newText)
        if (!ok) return "Replace skipped: target text not found in $safe"
        saveBackupIfExists(c, f)
        f.writeText(updated)
        return "OK: patched $safe (${orig.length} → ${updated.length} chars, backup saved)"
    }

    /** Pure JVM-testable defensive code reviewer detecting risky patterns & common bugs. */
    fun reviewCodeSnippet(code: String): List<String> {
        val findings = ArrayList<String>()
        val lines = code.lines()
        lines.forEachIndexed { idx, line ->
            val ln = idx + 1
            val low = line.lowercase(Locale.ROOT)
            if (Regex("AIza[0-9A-Za-z_\\-]{20,}|sk-[0-9A-Za-z]{20,}|ghp_[0-9A-Za-z]{20,}").containsMatchIn(line)) {
                findings.add("L$ln [HIGH] Possible hardcoded API key/token detected — move to env/vault.")
            }
            if (low.contains("http://") && !low.contains("localhost") && !low.contains("127.0.0.1")) {
                findings.add("L$ln [MEDIUM] Cleartext http:// URL — prefer https://.")
            }
            if (Regex("\\beval\\s*\\(|Runtime\\.getRuntime\\(\\)\\.exec").containsMatchIn(line)) {
                findings.add("L$ln [HIGH] Dynamic eval/exec detected — avoid injection risks.")
            }
            if (Regex("catch\\s*\\([^)]*\\)\\s*\\{\\s*\\}").containsMatchIn(line)) {
                findings.add("L$ln [LOW] Empty catch block — log or handle errors explicitly.")
            }
            if (low.contains("todo") || low.contains("fixme")) {
                findings.add("L$ln [INFO] Pending TODO/FIXME marker.")
            }
        }
        return findings.take(20)
    }

    /** Pure JVM-testable GitHub owner/repo normalizer. */
    fun normalizeGithubRepo(raw: String): String? {
        val cleaned = raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removeSuffix(".git")
            .trim('/')
        val parts = cleaned.split('/')
        if (parts.size != 2) return null
        val owner = parts[0]; val repo = parts[1]
        val okRx = Regex("^[A-Za-z0-9._-]{1,60}$")
        return if (okRx.matches(owner) && okRx.matches(repo)) "$owner/$repo" else null
    }

    fun fetchGithubRepoSummary(c: Context, rawRepo: String): String {
        val slug = normalizeGithubRepo(rawRepo) ?: return "Usage: gh owner/repo (e.g. gh octocat/Hello-World)"
        if (!NetworkUtils.isOnline(c)) return "Internet band hai — GitHub repo inspect karne ke liye online aao."
        return try {
            val conn = (URL("https://api.github.com/repos/$slug").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000; readTimeout = 7000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SarveshAgent/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            val txt = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            conn.disconnect()
            if (code !in 200..299) return "GitHub API HTTP $code for $slug (private ya invalid repo)."
            val o = JSONObject(txt)
            val desc = o.optString("description", "(no description)")
            val lang = o.optString("language", "unknown")
            val stars = o.optInt("stargazers_count", 0)
            val branch = o.optString("default_branch", "main")
            val lic = o.optJSONObject("license")?.optString("spdx_id").orEmpty().ifBlank { "none" }
            val out = "Repo: $slug\nDesc: $desc\nLang: $lang | Stars: $stars | Branch: $branch | License: $lic"
            saveResearchEntry(c, "github:$slug", out, "https://github.com/$slug", verified = true)
            out
        } catch (e: Exception) {
            "GitHub read fail: ${e.message ?: "network error"}"
        }
    }

    private const val PREF_RESEARCH = "sarvesh_research_history"
    private const val KEY_RESEARCH = "items"

    fun saveResearchEntry(c: Context, query: String, snippet: String, sourceUrl: String, verified: Boolean) {
        val sp = c.getSharedPreferences(PREF_RESEARCH, Context.MODE_PRIVATE)
        val arr = try { JSONArray(sp.getString(KEY_RESEARCH, "[]")) } catch (_: Exception) { JSONArray() }
        arr.put(
            JSONObject()
                .put("q", query.take(100))
                .put("s", snippet.take(400))
                .put("u", sourceUrl.take(200))
                .put("v", verified)
                .put("ts", System.currentTimeMillis())
        )
        while (arr.length() > 30) arr.remove(0)
        sp.edit().putString(KEY_RESEARCH, arr.toString()).apply()
    }

    fun loadResearchHistory(c: Context): List<String> {
        val arr = try { JSONArray(c.getSharedPreferences(PREF_RESEARCH, Context.MODE_PRIVATE).getString(KEY_RESEARCH, "[]")) } catch (_: Exception) { JSONArray() }
        val df = SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH)
        val out = ArrayList<String>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val badge = if (o.optBoolean("v")) "VERIFIED" else "LOCAL"
            val whenStr = df.format(Date(o.optLong("ts", 0L)))
            out.add("[$badge • $whenStr] ${o.optString("q")}\n${o.optString("s").take(140)}${o.optString("u").takeIf { it.isNotBlank() }?.let { "\nSource: $it" } ?: ""}")
        }
        return out
    }

    fun latestHtmlFile(c: Context): File? =
        wsList(c).firstOrNull { it.name.endsWith(".html", true) || it.name.endsWith(".htm", true) }

    fun wsList(c: Context): List<File> =
        workspaceDir(c).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun wsDelete(c: Context, nameRaw: String): Boolean {
        val f = File(workspaceDir(c), safeFileName(nameRaw))
        saveBackupIfExists(c, f)
        return f.exists() && f.delete()
    }

    fun wsGrep(c: Context, query: String): List<String> {
        val map = LinkedHashMap<String, String>()
        for (f in wsList(c)) {
            if (f.length() <= 200_000L) {
                try { map[f.name] = f.readText() } catch (_: Exception) {}
            }
        }
        return grepLines(map, query)
    }

    // Free live Web Research (DuckDuckGo Instant Answer + Wikipedia summary, 0 API key!)
    fun webSearchLive(c: Context, query: String): Pair<String, String> {
        val q = query.trim()
        if (q.isBlank()) return "Search topic khali hai." to ""
        if (!NetworkUtils.isOnline(c)) {
            val off = OfflineKnowledge.answer(q, "hinglish")?.second ?: ""
            saveResearchEntry(c, q, off.ifBlank { "Offline fallback" }, "", verified = false)
            return "Internet band hai — offline knowledge try kar raha hoon." to off
        }
        val enc = try { URLEncoder.encode(q, "UTF-8") } catch (_: Exception) { q }
        val sources = ArrayList<String>()
        var mainAns = ""
        try {
            val conn = (URL("https://api.duckduckgo.com/?q=$enc&format=json&no_html=1&skip_disambig=1").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4500; readTimeout = 6500; setRequestProperty("User-Agent", "SarveshAgent/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode in 200..299) {
                val o = JSONObject(conn.inputStream.bufferedReader().readText())
                val abs = o.optString("AbstractText").trim()
                val srcUrl = o.optString("AbstractURL").trim()
                if (abs.isNotBlank()) {
                    mainAns = abs.take(450)
                    if (srcUrl.isNotBlank()) sources.add(srcUrl)
                }
            }
            conn.disconnect()
        } catch (_: Exception) {}

        if (mainAns.isBlank()) {
            try {
                val wikiEnc = try { URLEncoder.encode(q.replace(' ', '_'), "UTF-8") } catch (_: Exception) { q }
                val conn = (URL("https://en.wikipedia.org/api/rest_v1/page/summary/$wikiEnc").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4500; readTimeout = 6500; setRequestProperty("User-Agent", "SarveshAgent/${BuildConfig.VERSION_NAME}")
                }
                if (conn.responseCode in 200..299) {
                    val o = JSONObject(conn.inputStream.bufferedReader().readText())
                    val ext = o.optString("extract").trim()
                    val pageUrl = o.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page").orEmpty()
                    if (ext.isNotBlank()) {
                        mainAns = ext.take(450)
                        if (pageUrl.isNotBlank()) sources.add(pageUrl)
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {}
        }

        if (mainAns.isBlank()) {
            return "'$q' par seedha instant answer nahi mila — browser search khol sakte ho." to "Query: $q\nConfidence: No verified instant source returned."
        }
        saveResearchEntry(c, q, mainAns, sources.firstOrNull().orEmpty(), verified = sources.isNotEmpty())
        val det = buildString {
            appendLine("Web Research [Verified Source]: $q")
            appendLine()
            appendLine(mainAns)
            if (sources.isNotEmpty()) appendLine("\nSource: ${sources.joinToString(" | ")}")
            else appendLine("\nConfidence: Instant summary (no direct URL returned).")
        }.trim()
        return mainAns.take(180) to det
    }

    fun fetchUrlReadable(c: Context, rawUrl: String): Pair<String, String> {
        val url = rawUrl.trim().let { if (!it.contains("://")) "https://$it" else it }
        if (!isSafeHttpsUrl(url)) {
            return "Security ke liye sirf public https:// URLs hi read ho sakte hain." to ""
        }
        if (!NetworkUtils.isOnline(c)) {
            return "Internet band hai — URL padhne ke liye online aao." to ""
        }
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000; readTimeout = 8000; setRequestProperty("User-Agent", "SarveshAgent/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            val html = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty().take(120_000)
            conn.disconnect()
            if (code !in 200..299) return "URL HTTP $code error mila." to ""
            val (title, body) = stripHtml(html)
            saveResearchEntry(c, title.ifBlank { url }, body.take(240), url, verified = true)
            val say = if (title.isNotBlank()) "$title — ${body.take(140)}" else body.take(160)
            say to "URL: $url\nTitle: ${title.ifBlank { "(none)" }}\n\n$body"
        } catch (e: Exception) {
            "URL read fail: ${e.message ?: "network error"}" to ""
        }
    }

    // Safe built-in mini-terminal (zero arbitrary OS exec / zero root risk!)
    fun runSafeCmd(c: Context, cmdLine: String): String {
        val trimmed = cmdLine.trim()
        if (trimmed.isEmpty()) return "Type 'help' for commands."
        val cmd = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val arg = trimmed.substringAfter(' ', "").trim()
        return when (cmd) {
            "help" -> """
Sarvesh Safe Terminal (Master AI v${BuildConfig.VERSION_NAME}):
  ls                        List workspace files
  cat <file>                Read workspace file
  grep <word>               Search across workspace files
  write <f> <text>          Create/overwrite workspace file (auto backup)
  replace <f> <old> => <new> Surgical edit in file (auto backup)
  restore <file>            Restore previous .bak backup
  review <file>             Static security & bug scan
  gh <owner/repo>           Read public GitHub repo info
  research                  Show saved research history
  rm <file>                 Delete workspace file (auto backup)
  ver                       Version, SDK, AI model & file count
  pwd                       Workspace folder path
  date                      Current local date/time
  mem                       RAM & storage telemetry
  battery                   Battery status
  net                       Online / Brain mode status
  streaks                   Duolingo & Matiks streak summary
  plugins                   Installed plugins list
  vip                       VIP urgent contacts list
  calc <expr>               Offline calculator
            """.trimIndent()
            "restore" -> if (arg.isBlank()) "Usage: restore <filename>" else wsRestoreBackup(c, arg)
            "review" -> {
                if (arg.isBlank()) "Usage: review <filename>"
                else {
                    val code = wsRead(c, arg) ?: return "File not found: $arg"
                    val hits = reviewCodeSnippet(code)
                    if (hits.isEmpty()) "Clean scan: no obvious issues found in $arg."
                    else hits.joinToString("\n")
                }
            }
            "gh" -> fetchGithubRepoSummary(c, arg)
            "research" -> loadResearchHistory(c).let { if (it.isEmpty()) "(no research history yet)" else it.take(8).joinToString("\n---\n") }
            "ver" -> "Sarvesh v${BuildConfig.VERSION_NAME} | SDK ${Build.VERSION.SDK_INT} | Model: ${ScreenQa.lastGameAiModel.ifBlank { "auto" }} | Files: ${wsList(c).size}"
            "pwd" -> workspaceDir(c).absolutePath
            "date" -> SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.ENGLISH).format(Date())
            "ls" -> {
                val files = wsList(c)
                if (files.isEmpty()) "(workspace empty — use 'write hello.txt namaste')"
                else files.joinToString("\n") { "${it.name}  (${it.length()} B)" }
            }
            "cat" -> if (arg.isBlank()) "Usage: cat <filename>" else wsRead(c, arg) ?: "File not found: $arg"
            "grep" -> {
                if (arg.isBlank()) "Usage: grep <query>"
                else wsGrep(c, arg).let { if (it.isEmpty()) "No matches for '$arg'" else it.joinToString("\n") }
            }
            "write" -> {
                val name = arg.substringBefore(' ').trim()
                val body = arg.substringAfter(' ', "")
                if (name.isBlank()) "Usage: write <file> <content>"
                else {
                    val f = wsWrite(c, name, body)
                    "Wrote ${f.length()} B -> ${f.name}"
                }
            }
            "replace" -> {
                val name = arg.substringBefore(' ').trim()
                val rest = arg.substringAfter(' ', "")
                if (name.isBlank() || !rest.contains("=>")) "Usage: replace <file> <old> => <new>"
                else {
                    val oldTxt = rest.substringBefore("=>").trim()
                    val newTxt = rest.substringAfter("=>").trim()
                    wsReplace(c, name, oldTxt, newTxt)
                }
            }
            "rm" -> if (wsDelete(c, arg)) "Deleted $arg" else "Not found: $arg"
            "mem" -> {
                val h = ModelDownloadManager.deviceHealth(c)
                "RAM Free: ${h.availRamMb}/${h.totalRamMb} MB | Storage Free: ${h.availStorageMb}/${h.totalStorageMb} MB | SDK ${Build.VERSION.SDK_INT}"
            }
            "battery" -> {
                val bi = c.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                val lvl = bi?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val sc = bi?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
                "Battery: ${if (lvl >= 0) (lvl * 100 / sc) else 0}%"
            }
            "net" -> "Online: ${NetworkUtils.isOnline(c)} | BrainMode: ${NetworkUtils.brainMode(c)} | BT: ${BluetoothMicRouter.currentRouteLabel}"
            "streaks" -> StreakPilot.formatSummary(c) + " | Active: ${StreakPilot.isActive} | Moves: ${StreakPilot.playedCount}"
            "plugins" -> {
                val pls = PluginManager.list(c)
                if (pls.isEmpty()) "(0 plugins installed — open Plugin Store)"
                else pls.joinToString("\n") { "${if (it.enabled) "ON" else "OFF"}  ${it.name}  [\"${it.trigger}\" -> ${it.kind}]" }
            }
            "vip" -> VipAlerts.list(c).let { if (it.isEmpty()) "(0 VIP contacts)" else it.joinToString(", ") }
            "calc" -> OfflineMath.tryEvaluate(arg, "en")?.first ?: "Could not evaluate: $arg"
            else -> "Unknown command '$cmd'. Type 'help' for built-in tools."
        }
    }
}
