package com.nitin.jarvis

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class ScreenQaResult(val say: String, val detail: String, val suggestedTap: String = "")

// Real Screen Q&A Engine (replaces the old "Screen summary screen par hai!" placeholder!).
// Reads visible screen text + clickable options (excluding Sarvesh's own window & keyboard),
// then answers directly:
//   1. Math/arithmetic/comparison expressions -> exact solved answer offline
//   2. MCQs / Duolingo / trivia questions -> Gemini Vision/Text online, or offline vocab/knowledge/overlap
//   3. Specific questions about visible content ("kiski mail hai", "price kitna hai") -> direct matching answer
//   4. General screen summary -> speaks the REAL top content lines instead of boilerplate!
object ScreenQa {

    private val UI_NOISE = setOf(
        "back", "home", "recents", "menu", "more options", "navigate up",
        "search", "settings", "close", "share", "copy", "like", "comment"
    )

    // Built-in offline Duolingo starter vocab (Hindi<->English, Spanish<->English, French<->English)
    val DUOLINGO_VOCAB: Map<String, List<String>> = mapOf(
        "namaste" to listOf("hello", "hi", "greetings"),
        "नमस्ते" to listOf("hello", "hi"),
        "shukriya" to listOf("thank you", "thanks"),
        "dhanyavad" to listOf("thank you", "thanks"),
        "धन्यवाद" to listOf("thank you", "thanks"),
        "paani" to listOf("water"),
        "पानी" to listOf("water"),
        "chai" to listOf("tea"),
        "चाय" to listOf("tea"),
        "doodh" to listOf("milk"),
        "दूध" to listOf("milk"),
        "khana" to listOf("food", "eat", "meal"),
        "खाना" to listOf("food", "eat"),
        "ghar" to listOf("house", "home"),
        "घर" to listOf("house", "home"),
        "kitab" to listOf("book"),
        "किताब" to listOf("book"),
        "seb" to listOf("apple"),
        "सेब" to listOf("apple"),
        "ladka" to listOf("boy"),
        "लड़का" to listOf("boy"),
        "ladki" to listOf("girl"),
        "लड़की" to listOf("girl"),
        "aadmi" to listOf("man"),
        "आदमी" to listOf("man"),
        "aurat" to listOf("woman"),
        "औरत" to listOf("woman"),
        "haan" to listOf("yes"),
        "हाँ" to listOf("yes"),
        "nahi" to listOf("no"),
        "नहीं" to listOf("no"),
        "billi" to listOf("cat"),
        "बिल्ली" to listOf("cat"),
        "kutta" to listOf("dog"),
        "कुत्ता" to listOf("dog"),
        "dost" to listOf("friend"),
        "दोस्त" to listOf("friend"),
        "naam" to listOf("name"),
        "नाम" to listOf("name"),
        "mera" to listOf("my"),
        "मेरा" to listOf("my"),
        "aap" to listOf("you"),
        "आप" to listOf("you"),
        "main" to listOf("i", "am"),
        "मैं" to listOf("i"),
        "hola" to listOf("hello", "hi"),
        "adios" to listOf("goodbye", "bye"),
        "adiós" to listOf("goodbye", "bye"),
        "gracias" to listOf("thank you", "thanks"),
        "agua" to listOf("water"),
        "leche" to listOf("milk"),
        "pan" to listOf("bread"),
        "café" to listOf("coffee"),
        "cafe" to listOf("coffee"),
        "té" to listOf("tea"),
        "manzana" to listOf("apple"),
        "gato" to listOf("cat"),
        "perro" to listOf("dog"),
        "casa" to listOf("house", "home"),
        "libro" to listOf("book"),
        "niño" to listOf("boy", "child"),
        "niña" to listOf("girl"),
        "hombre" to listOf("man"),
        "mujer" to listOf("woman"),
        "sí" to listOf("yes"),
        "bonjour" to listOf("hello", "good morning"),
        "merci" to listOf("thank you", "thanks"),
        "eau" to listOf("water"),
        "lait" to listOf("milk"),
        "pain" to listOf("bread"),
        "chat" to listOf("cat"),
        "chien" to listOf("dog"),
        "maison" to listOf("house", "home"),
        "pomme" to listOf("apple"),
        // German <-> Hindi / English core Duolingo A1 vocab
        "die rechnung" to listOf("बिल", "bill", "receipt"),
        "rechnung" to listOf("बिल", "bill", "receipt"),
        "der kaffee" to listOf("कॉफ़ी", "कॉफी", "coffee"),
        "kaffee" to listOf("कॉफ़ी", "कॉफी", "coffee"),
        "der tee" to listOf("चाय", "tea"),
        "tee" to listOf("चाय", "tea"),
        "das wasser" to listOf("पानी", "water"),
        "wasser" to listOf("पानी", "water"),
        "die milch" to listOf("दूध", "milk"),
        "milch" to listOf("दूध", "milk"),
        "das brot" to listOf("रोटी", "ब्रेड", "bread"),
        "brot" to listOf("रोटी", "ब्रेड", "bread"),
        "der apfel" to listOf("सेब", "apple"),
        "apfel" to listOf("सेब", "apple"),
        "der mann" to listOf("आदमी", "पुरुष", "man"),
        "die frau" to listOf("औरत", "महिला", "woman"),
        "der junge" to listOf("लड़का", "boy"),
        "das mädchen" to listOf("लड़की", "girl"),
        "die katze" to listOf("बिल्ली", "cat"),
        "der hund" to listOf("कुत्ता", "dog"),
        "das haus" to listOf("घर", "house", "home"),
        "das buch" to listOf("किताब", "पुस्तक", "book"),
        "hallo" to listOf("नमस्ते", "hello", "hi"),
        "danke" to listOf("धन्यवाद", "शुक्रिया", "thanks", "thank you"),
        "tschüss" to listOf("अलविदा", "bye", "goodbye"),
        "bitte" to listOf("कृपया", "please"),
        "guten morgen" to listOf("सुप्रभात", "good morning"),
        "gute nacht" to listOf("शुभ रात्रि", "good night"),
        "der zug" to listOf("ट्रेन", "train"),
        "der bus" to listOf("बस", "bus"),
        "die straße" to listOf("सड़क", "street", "road"),
        "der bahnhof" to listOf("स्टेशन", "station"),
        "die speisekarte" to listOf("मेनू", "menu"),
        "speisekarte" to listOf("मेनू", "menu"),
        "der salat" to listOf("सलाद", "salad"),
        "die suppe" to listOf("सूप", "soup"),
        "der reis" to listOf("चावल", "rice"),
        "der käse" to listOf("पनीर", "चीज़", "cheese"),
        "der zucker" to listOf("चीनी", "sugar"),
        "das salz" to listOf("नमक", "salt"),
        "das ei" to listOf("अंडा", "egg"),
        "der fisch" to listOf("मछली", "fish"),
        "der tisch" to listOf("मेज़", "मेज", "table"),
        "der stuhl" to listOf("कुर्सी", "chair"),
        "das zimmer" to listOf("कमरा", "room"),
        "der schlüssel" to listOf("चाबी", "key"),
        "die tasche" to listOf("बैग", "थैला", "bag"),
        "der koffer" to listOf("सूटकेस", "suitcase"),
        "das geld" to listOf("पैसा", "पैसे", "money"),
        "der preis" to listOf("कीमत", "price"),
        "das hotel" to listOf("होटल", "hotel"),
        "der pass" to listOf("पासपोर्ट", "passport"),
        "die uhr" to listOf("घड़ी", "watch", "clock"),
        "die mutter" to listOf("माँ", "माता", "mother", "mom"),
        "der vater" to listOf("पिता", "पापा", "father", "dad"),
        "der bruder" to listOf("भाई", "brother"),
        "die schwester" to listOf("बहन", "sister"),
        "der freund" to listOf("दोस्त", "मित्र", "friend"),
        "die schule" to listOf("स्कूल", "विद्यालय", "school"),
        "der arzt" to listOf("डॉक्टर", "doctor"),
        "essen" to listOf("खाना", "eat", "food"),
        "trinken" to listOf("पीना", "drink"),
        "schlafen" to listOf("सोना", "sleep"),
        "lernen" to listOf("सीखना", "learn", "study"),
        "groß" to listOf("बड़ा", "big", "large"),
        "klein" to listOf("छोटा", "small"),
        "heiß" to listOf("गर्म", "hot"),
        "kalt" to listOf("ठंडा", "cold"),
        "gut" to listOf("अच्छा", "good"),
        "schlecht" to listOf("बुरा", "bad"),
        "ja" to listOf("हाँ", "हां", "yes"),
        "nein" to listOf("नहीं", "no"),
        "sport" to listOf("खेल", "स्पोर्ट", "sport"),
        "hier" to listOf("यहाँ", "यहां", "here"),
        "dort" to listOf("वहाँ", "वहां", "there"),
        "tochter" to listOf("बेटी", "पुत्री", "daughter"),
        "die tochter" to listOf("बेटी", "पुत्री", "daughter"),
        "sohn" to listOf("बेटा", "पुत्र", "son"),
        "der sohn" to listOf("बेटा", "पुत्र", "son"),
        "musik" to listOf("संगीत", "म्यूज़िक", "music"),
        "die musik" to listOf("संगीत", "म्यूज़िक", "music"),
        "zeit" to listOf("समय", "वक़्त", "time"),
        "arbeit" to listOf("काम", "नौकरी", "work"),
        "stadt" to listOf("शहर", "city"),
        "land" to listOf("देश", "country"),
        "auto" to listOf("गाड़ी", "कार", "car"),
        "tag" to listOf("दिन", "day"),
        "nacht" to listOf("रात", "night"),
        "familie" to listOf("परिवार", "family"),
        "buch" to listOf("किताब", "पुस्तक", "book"),
        "schule" to listOf("स्कूल", "विद्यालय", "school"),
        "haus" to listOf("घर", "house", "home"),
        "katze" to listOf("बिल्ली", "cat"),
        "hund" to listOf("कुत्ता", "dog"),
        "mutter" to listOf("माँ", "माता", "mother"),
        "vater" to listOf("पिता", "पापा", "father"),
        "bruder" to listOf("भाई", "brother"),
        "schwester" to listOf("बहन", "sister"),
        "freund" to listOf("दोस्त", "मित्र", "friend"),
        "arzt" to listOf("डॉक्टर", "doctor"),
        "frau" to listOf("औरत", "महिला", "woman"),
        "mann" to listOf("आदमी", "पुरुष", "man"),
        "junge" to listOf("लड़का", "boy"),
        "mädchen" to listOf("लड़की", "girl"),
        "zimmer" to listOf("कमरा", "room"),
        "geld" to listOf("पैसा", "पैसे", "money")
    )

    private val DUO_INTRO_NOISE = setOf(
        "नया शब्द", "नया", "शब्द", "सही फ़ोटो चुनें", "सही फोटो चुनें", "सही जवाब चुनें",
        "शब्दों और फ़ोटो को मिलाएँ", "शब्दों और फोटो को मिलाएँ", "शब्दों को मिलाएँ", "जोड़ियाँ मिलाएँ",
        "tap the matching pairs", "match the pairs", "paare zuordnen",
        "new word", "select the correct image", "choose the correct image", "neues wort",
        "जाँचें", "जांचें", "चेक", "चेक करें", "check", "continue", "next",
        "आगे बढ़ें", "आगे चलें", "जारी रखें", "जारी रखो", "शुरू करें", "चलो शुरू करें",
        "अभी सुन नहीं सकते", "मैं अभी सुन नहीं सकता", "अभी बोल नहीं सकते", "मैं अभी बोल नहीं सकता",
        "can't listen now", "can't speak now", "छोड़ें", "अभी नहीं", "skip", "अगला"
    ).map { StreakPilot.normalizeLabel(it) }.toSet()

    private val MATCH_PAIRS_HINTS = listOf(
        "शब्दों और फोटो को मिला", "शब्दों को मिला", "जोड़ियां मिला", "जोड़े मिला",
        "tap the matching pairs", "match the pairs", "match pairs", "paare zuordnen", "select the matching pairs"
    ).map { StreakPilot.normalizeLabel(it) }

    fun isMatchPairsScreen(lines: List<String>): Boolean {
        return lines.any { raw ->
            val nl = StreakPilot.normalizeLabel(raw)
            MATCH_PAIRS_HINTS.any { nl.contains(it) }
        }
    }

    // Pure JVM-testable Duolingo Match-Pairs solver: returns STRICT even-length [a1, b1, a2, b2, ...] pairs!
    fun solveOfflineMatchPairs(
        lines: List<String>,
        options: List<String>,
        skipPairKeys: Set<String> = emptySet()
    ): List<String> {
        if (!isMatchPairsScreen(lines) || options.size < 2) return emptyList()
        val optMap = LinkedHashMap<String, String>()
        for (item in options) {
            val n = StreakPilot.normalizeLabel(item)
            if (n.isBlank() || n in DUO_INTRO_NOISE || n.contains("एनर्जी") || n.contains("energy")) continue
            if (n.all { it.isDigit() || it == ' ' }) continue
            if (!optMap.containsKey(n)) optMap[n] = item
        }
        val usedNorms = HashSet<String>()
        val result = ArrayList<String>()
        for ((src, targets) in DUOLINGO_VOCAB.entries.sortedByDescending { it.key.length }) {
            val srcNorm = StreakPilot.normalizeLabel(src)
            if (srcNorm.length < 2 || srcNorm in usedNorms) continue
            val srcLabel = optMap[srcNorm] ?: continue
            for (t in targets) {
                val tn = StreakPilot.normalizeLabel(t)
                if (tn.isBlank() || tn == srcNorm || tn in usedNorms) continue
                val tgtLabel = optMap[tn] ?: continue
                val pKey = canonicalPairKey(srcLabel, tgtLabel)
                if (pKey in skipPairKeys) continue
                usedNorms.add(srcNorm)
                usedNorms.add(tn)
                result.add(srcLabel)
                result.add(tgtLabel)
                break
            }
        }
        return result
    }

    fun canonicalPairKey(a: String, b: String): String {
        val na = StreakPilot.normalizeLabel(a)
        val nb = StreakPilot.normalizeLabel(b)
        return if (na <= nb) "$na|$nb" else "$nb|$na"
    }

    // Exact-match starter German->Hindi Duolingo A1 sentences (only fires when ALL words exist verbatim in options!)
    val DUOLINGO_SENTENCES: Map<String, List<String>> = mapOf(
        "die rechnung ist hier" to listOf("बिल", "यहाँ", "है"),
        "der kaffee ist heiß" to listOf("कॉफ़ी", "गर्म", "है"),
        "der kaffee ist heiss" to listOf("कॉफ़ी", "गर्म", "है"),
        "das wasser ist kalt" to listOf("पानी", "ठंडा", "है"),
        "das brot ist gut" to listOf("रोटी", "अच्छा", "है"),
        "ich trinke kaffee" to listOf("मैं", "कॉफ़ी", "पीता", "हूँ"),
        "ich trinke tee" to listOf("मैं", "चाय", "पीता", "हूँ"),
        "ich trinke wasser" to listOf("मैं", "पानी", "पीता", "हूँ"),
        "ich esse brot" to listOf("मैं", "रोटी", "खाता", "हूँ"),
        "das ist ein buch" to listOf("यह", "एक", "किताब", "है"),
        "das ist mein bruder" to listOf("यह", "मेरा", "भाई", "है"),
        "das ist meine mutter" to listOf("यह", "मेरी", "माँ", "है")
    )

    private val SENTENCE_PROMPT_HINTS = listOf(
        "इस वाक्य का अनुवाद", "वाक्य का अनुवाद", "translate this sentence",
        "write this in", "इसे हिंदी में", "इसे अंग्रेजी में", "इसे जर्मन में",
        "übersetze diesen satz", "tap what you hear"
    ).map { StreakPilot.normalizeLabel(it) }

    private val DUO_QUIZ_PROMPT_HINTS = listOf(
        "सही फ़ोटो चुनें", "सही फोटो चुनें", "सही जवाब चुनें",
        "select the correct image", "choose the correct image"
    ).map { StreakPilot.normalizeLabel(it) }

    fun isDuoImageQuizScreen(lines: List<String>): Boolean {
        return lines.any { raw ->
            val nl = StreakPilot.normalizeLabel(raw)
            DUO_QUIZ_PROMPT_HINTS.any { nl.contains(it) }
        }
    }

    // Detects full-sentence word-bank translation screens so single-word offline matcher NEVER submits a partial answer!
    fun isSentenceTranslationScreen(lines: List<String>, options: List<String> = emptyList()): Boolean {
        val normLines = lines.map { StreakPilot.normalizeLabel(it) }
        if (normLines.any { nl -> SENTENCE_PROMPT_HINTS.any { nl.contains(it) } }) return true
        if (options.size >= 4 && !isMatchPairsScreen(lines)) {
            return lines.any { raw ->
                val t = raw.trim()
                val words = StreakPilot.normalizeLabel(t).split(" ").filter { it.isNotBlank() }
                words.size >= 4 && (t.endsWith(".") || t.endsWith("।") || t.endsWith("?")) &&
                    !t.contains("एनर्जी") && !t.lowercase(Locale.ROOT).contains("energy")
            }
        }
        return false
    }

    // Exact full-sentence offline solver: returns ordered clickable labels ONLY when EVERY word is present verbatim!
    fun solveOfflineSentence(lines: List<String>, options: List<String>): List<String>? {
        if (options.isEmpty()) return null
        val normLines = lines.map { StreakPilot.normalizeLabel(it) }.toSet()
        val optMap = LinkedHashMap<String, String>()
        for (item in options) {
            val n = StreakPilot.normalizeLabel(item)
            if (n.isNotBlank() && n !in DUO_INTRO_NOISE && !optMap.containsKey(n)) optMap[n] = item
        }
        if (optMap.isEmpty()) return null
        for ((src, words) in DUOLINGO_SENTENCES) {
            val srcNorm = StreakPilot.normalizeLabel(src)
            if (normLines.contains(srcNorm)) {
                val mapped = ArrayList<String>()
                var allFound = true
                for (w in words) {
                    val wn = StreakPilot.normalizeLabel(w)
                    val hit = optMap[wn] ?: if (wn == "काफी") optMap["कॉफी"] else null
                    if (hit == null) {
                        allFound = false
                        break
                    }
                    mapped.add(hit)
                }
                if (allFound && mapped.isNotEmpty()) return mapped
            }
        }
        return null
    }

    private fun hasWordToken(lineNorm: String, tokenNorm: String): Boolean {
        if (tokenNorm.isEmpty()) return false
        return lineNorm == tokenNorm ||
            lineNorm.startsWith("$tokenNorm ") ||
            lineNorm.endsWith(" $tokenNorm") ||
            lineNorm.contains(" $tokenNorm ")
    }

    // Pure JVM-testable offline Duo/MCQ/New-Word matcher (works on clickables AND nested photo-card lines!)
    fun solveOfflineQuiz(lines: List<String>, options: List<String>): String? {
        // NEVER tap a single unpaired word on sentence-translation OR match-pairs screens!
        if (isSentenceTranslationScreen(lines, options) || isMatchPairsScreen(lines)) return null
        val normLines = lines.map { StreakPilot.normalizeLabel(it) }

        fun tryMatchPool(pool: List<String>): String? {
            if (pool.isEmpty()) return null
            val optMap = LinkedHashMap<String, String>()
            for (item in pool) {
                val n = StreakPilot.normalizeLabel(item)
                if (n.isNotBlank() && n !in DUO_INTRO_NOISE && !optMap.containsKey(n)) {
                    optMap[n] = item
                }
            }
            if (optMap.isEmpty()) return null
            // Sort longest source keys first so "die rechnung" beats generic "ein" / "ja"
            for ((src, targets) in DUOLINGO_VOCAB.entries.sortedByDescending { it.key.length }) {
                val srcNorm = StreakPilot.normalizeLabel(src)
                if (srcNorm.length < 2) continue
                val srcHit = normLines.any { hasWordToken(it, srcNorm) }
                if (srcHit) {
                    val hit = targets.firstOrNull { optMap.containsKey(StreakPilot.normalizeLabel(it)) }
                    if (hit != null) {
                        val candidate = optMap[StreakPilot.normalizeLabel(hit)]
                        if (candidate != null && StreakPilot.normalizeLabel(candidate) != srcNorm) return candidate
                    }
                }
                if (targets.any { t ->
                        val tn = StreakPilot.normalizeLabel(t)
                        tn.length >= 2 && normLines.any { it == tn || (tn.length >= 3 && hasWordToken(it, tn)) }
                    }) {
                    if (optMap.containsKey(srcNorm)) return optMap[srcNorm]
                }
            }
            return null
        }

        // 1. First match against explicit clickable options (cleanest!)
        tryMatchPool(options)?.let { return it }

        // 2. Fallback: match against ALL screen lines (catches Duolingo photo cards like "die Rechnung | बिल"!)
        val contentLines = lines.filter { raw ->
            val nl = StreakPilot.normalizeLabel(raw)
            nl.length in 1..40 && !nl.contains("एनर्जी") && !nl.contains("energy") &&
                !nl.all { it.isDigit() || it == ' ' } && nl !in DUO_INTRO_NOISE
        }
        tryMatchPool(contentLines)?.let { return it }

        // 3. Smart "नया शब्द" / "New word" intro heuristic: ONLY when unambiguous (prompt + single translation)!
        val isNewWordIntro = normLines.any { it.contains("नया शब्द") || it.contains("new word") || it.contains("neues wort") }
        if (isNewWordIntro && contentLines.size == 2) {
            val prev = contentLines[0].trim()
            val last = contentLines[1].trim()
            if (last.length in 1..24 && prev.length in 2..28 && !last.equals(prev, true)) {
                return last
            }
        }
        return null
    }

    // Pure JVM-testable offline screen Q&A (no Android Context required!)
    fun answerOffline(
        userQuestion: String,
        appLabel: String,
        lines: List<String>,
        options: List<String>,
        lang: String
    ): ScreenQaResult {
        val hi = lang == "hi"
        val cleanLines = lines.map { it.trim() }
            .filter { it.length >= 2 && it.lowercase(Locale.ROOT) !in UI_NOISE }
            .distinct()

        if (cleanLines.isEmpty()) {
            val msg = if (hi) "स्क्रीन पर पढ़ने लायक टेक्स्ट नहीं मिला — शायद यह Canvas/Image ऐप है।"
            else "Screen par padhne layak text nahi mila — shayad ye canvas/image screen hai."
            return ScreenQaResult(msg, "")
        }

        // 1. Check if there is a math question right on screen!
        val mathHit = StreakPilot.extractAndSolveMath(cleanLines)
        if (mathHit != null) {
            val say = if (hi) "स्क्रीन का सवाल ${mathHit.expression} है — सही जवाब ${mathHit.answerText} है।"
            else "Screen par sawal '${mathHit.expression}' hai — sahi jawab '${mathHit.answerText}' hai!"
            val det = "App: $appLabel\nSawal: ${mathHit.expression}\nJawab: ${mathHit.answerText}"
            return ScreenQaResult(say, det, suggestedTap = mathHit.answerText)
        }

        // 2. Check offline Duolingo / vocab MCQ match
        val quizHit = solveOfflineQuiz(cleanLines, options)
        if (quizHit != null) {
            val say = if (hi) "सही जवाब '$quizHit' लग रहा है!" else "Sahi jawab '$quizHit' lag raha hai!"
            val det = "App: $appLabel\nScreen: ${cleanLines.take(5).joinToString(" | ")}\nMatch: $quizHit"
            return ScreenQaResult(say, det, suggestedTap = quizHit)
        }

        // 3. Check if screen contains a question or user asked a targeted question
        val qLow = userQuestion.lowercase(Locale.ROOT)
        val isGeneric = qLow.isBlank() || listOf(
            "read screen", "screen padh", "screen par kya", "kya dikh", "summarize", "sawal jawab",
            "स्क्रीन पढ़", "स्क्रीन पर क्या", "सवाल जवाब"
        ).any { qLow.contains(it) } && !qLow.contains("price") && !qLow.contains("kitn") && !qLow.contains("kaun") && !qLow.contains("kiski")

        val questionLine = cleanLines.firstOrNull { it.contains("?") }

        if (!isGeneric) {
            // Try OfflineMath / OfflineKnowledge on the screen question line or user query
            val probe = questionLine ?: userQuestion
            OfflineMath.tryEvaluate(probe, lang)?.let { (s, d) ->
                return ScreenQaResult(s, "App: $appLabel\n$d")
            }
            OfflineKnowledge.answer(probe, lang, "")?.let { (s, d) ->
                return ScreenQaResult(s, "App: $appLabel\n$d")
            }
            // Keyword match against visible lines (e.g. "price kitna hai", "otp", "sender")
            val stop = setOf("screen", "par", "mein", "hai", "kya", "ka", "ki", "ke", "batao", "do", "ye", "is", "sawal", "jawab", "answer", "what", "the", "on", "this")
            val kw = qLow.replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .split(Regex("\\s+")).filter { it.length >= 2 && it !in stop }
            val matched = cleanLines.filter { ln ->
                val ll = ln.lowercase(Locale.ROOT)
                kw.any { ll.contains(it) }
            }
            if (matched.isNotEmpty()) {
                val best = matched.take(3).joinToString(". ")
                return ScreenQaResult(best.take(200), "App: $appLabel\nMatches:\n• " + matched.take(8).joinToString("\n• "))
            }
        }

        // 4. Direct content-first summary (NEVER just "Screen summary screen par hai!")
        val topSpoken = buildString {
            if (appLabel.isNotBlank()) append(if (hi) "$appLabel खुला है। " else "$appLabel khula hai. ")
            if (questionLine != null) {
                append(if (hi) "सवाल दिख रहा है: ${questionLine.take(120)}. " else "Sawal dikh raha hai: ${questionLine.take(120)}. ")
            } else {
                append(cleanLines.take(3).joinToString(". ").take(170))
            }
            if (options.isNotEmpty()) {
                append(if (hi) " विकल्प: ${options.take(4).joinToString(", ")}." else " Options: ${options.take(4).joinToString(", ")}.")
            }
        }.trim()

        val detail = buildString {
            append("App: $appLabel\n\nVisible Screen:\n")
            cleanLines.take(16).forEach { append("• ").append(it.take(120)).append('\n') }
            if (options.isNotEmpty()) {
                append("\nClickable Options:\n").append(options.take(12).joinToString("  •  "))
            }
        }.trim()

        return ScreenQaResult(topSpoken, detail)
    }

    // Full Android Screen Q&A (uses Gemini Text/Vision when API key + internet are active, else rich offline engine!)
    fun answerLive(
        c: Context,
        userQuestion: String,
        acc: JarvisAccessibility,
        lang: String,
        tapAnswerIfFound: Boolean = false
    ): ScreenQaResult {
        val dump = acc.collectScreenDump() ?: return ScreenQaResult(
            if (lang == "hi") "अभी कोई दूसरी ऐप स्क्रीन पर नहीं दिखी।" else "Abhi koi dusri app screen par nahi dikhi.",
            ""
        )
        val appLabel = try {
            val ai = c.packageManager.getApplicationInfo(dump.pkg, 0)
            c.packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            dump.pkg.substringAfterLast('.')
        }

        val key = (c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("key", "") ?: "")
            .filter { !it.isWhitespace() }
        val online = NetworkUtils.isOnline(c)
        val mode = NetworkUtils.brainMode(c)

        if (mode != NetworkUtils.MODE_OFFLINE && online && key.isNotBlank()) {
            val onlineAns = askGeminiScreen(key, userQuestion, appLabel, dump.lines, dump.clickables, null, lang)
            if (onlineAns != null) {
                if (tapAnswerIfFound && onlineAns.suggestedTap.isNotBlank()) {
                    acc.tapGameOption(onlineAns.suggestedTap, setOf(dump.pkg), ::isSensitiveTap)
                }
                return onlineAns
            }
        }

        val offline = answerOffline(userQuestion, appLabel, dump.lines, dump.clickables, lang)
        if (tapAnswerIfFound && offline.suggestedTap.isNotBlank()) {
            val tapped = acc.tapGameOption(offline.suggestedTap, setOf(dump.pkg), ::isSensitiveTap)
            if (tapped) {
                return offline.copy(say = offline.say + " (Maine tap bhi kar diya!)")
            }
        }
        return offline
    }

    private fun isSensitiveTap(lbl: String): Boolean =
        JarvisAccessibility.isBlockedSensitiveClick(lbl) || StreakPilot.isBlockedGamePromo(lbl)

    fun askGeminiScreen(
        key: String,
        userQuestion: String,
        appLabel: String,
        lines: List<String>,
        options: List<String>,
        screenshotBmp: Bitmap?,
        lang: String
    ): ScreenQaResult? {
        val rule = if (lang == "hi") "Shuddh simple Hindi (Devanagari) mein jawab do." else "Clear concise Hinglish (Roman) mein jawab do."
        val q = userQuestion.ifBlank { "Screen par jo bhi sawal ya important baat hai, uska seedha jawab do." }
        val sys = """Tum Sarvesh ho. User apne Android phone ki CURRENT SCREEN ke baare mein pooch raha hai.
$rule KABHI mat kaho ki 'screen summary screen par hai' — SEEDHA jawab bolkar do!
Sirf JSON return karo: {"say":"seedha 1-2 line ka jawab","detail":"poora explanation ya options","tap":"exact clickable option text agar koi sahi MCQ/button dabana ho warna empty"}"""
        val contentText = buildString {
            append("App: $appLabel\n")
            append("User question: $q\n")
            if (lines.isNotEmpty()) append("Visible text:\n").append(lines.take(45).joinToString("\n")).append('\n')
            if (options.isNotEmpty()) append("Clickable buttons/options:\n").append(options.take(25).joinToString(" | "))
        }
        val parts = JSONArray().put(JSONObject().put("text", contentText))
        if (screenshotBmp != null) {
            try {
                val bos = ByteArrayOutputStream()
                screenshotBmp.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
            } catch (_: Exception) {}
        }
        val bodyBase = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sys))))
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))

        val attempted = HashSet<String>()
        fun tryModelOnline(model: String): ScreenQaResult? {
            attempted.add(model)
            return try {
                val gc = JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 480)
                GeminiModels.applyThinkingConfig(gc, model)
                val body = JSONObject(bodyBase.toString()).put("generationConfig", gc)
                val conn = URL("${GeminiModels.BASE_URL}/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.connectTimeout = 5000; conn.readTimeout = 11000
                conn.setRequestProperty("x-goog-api-key", key)
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                val resp = (if (code < 300) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                conn.disconnect()
                if (code in 200..299) {
                    val txt = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")?.trim().orEmpty()
                    val s = txt.indexOf('{'); val e = txt.lastIndexOf('}')
                    if (s >= 0 && e > s) {
                        val obj = JSONObject(txt.substring(s, e + 1))
                        val say = obj.optString("say").trim()
                        val det = obj.optString("detail").trim()
                        val tap = obj.optString("tap").trim()
                        if (say.isNotBlank()) {
                            GeminiModels.rememberSuccess(key, model)
                            return ScreenQaResult(say, det, tap)
                        }
                    }
                }
                null
            } catch (_: Exception) { null }
        }

        for (model in GeminiModels.getCandidates(key).take(3)) {
            tryModelOnline(model)?.let { return it }
        }
        for (model in GeminiModels.discoverModels(key).filter { it !in attempted }.take(2)) {
            tryModelOnline(model)?.let { return it }
        }
        return null
    }

    // Diagnostic fields for StreakPilot live HUD (never store secrets/keys!)
    @Volatile var lastGameAiError: String = ""
    @Volatile var lastGameAiModel: String = ""
    @Volatile var lastGameAiHttpCode: Int = 0

    // Gemini-backed Duolingo / Matiks / Canvas Game Solver
    // Supports text-label taps, multi-word bank sequences, typing, AND Vision tap_xy (0..1000 normalized screen coordinates!)
    data class GameMove(
        val action: String,
        val targets: List<String> = emptyList(),
        val typeText: String = "",
        val reason: String = "",
        val tapX: Int = -1,
        val tapY: Int = -1
    )

    // Pure JVM-testable parser for Gemini game move JSON (handles markdown fences & tap_xy 0..1000 or 0..1 normalization)
    fun parseGameMoveJson(rawTxt: String): GameMove? {
        val cleaned = rawTxt.replace("```json", "", ignoreCase = true).replace("```", "").trim()
        val s = cleaned.indexOf('{')
        val e = cleaned.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return try {
            val obj = JSONObject(cleaned.substring(s, e + 1))
            var action = obj.optString("action", "wait").lowercase(Locale.ROOT).trim()
            val arr = obj.optJSONArray("targets")
            val tgts = ArrayList<String>()
            if (arr != null) for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotBlank() && !isSensitiveTap(item)) tgts.add(item)
            }
            var tx = -1
            var ty = -1
            val xyArr = obj.optJSONArray("tap_xy")
            if (xyArr != null && xyArr.length() >= 2) {
                val rx = xyArr.optDouble(0, Double.NaN)
                val ry = xyArr.optDouble(1, Double.NaN)
                if (rx.isFinite() && ry.isFinite() && rx >= 0.0 && ry >= 0.0) {
                    val nx = if (rx <= 1.0 && ry <= 1.0 && (rx > 0.0 || ry > 0.0)) (rx * 1000.0).toInt() else rx.toInt()
                    val ny = if (rx <= 1.0 && ry <= 1.0 && (rx > 0.0 || ry > 0.0)) (ry * 1000.0).toInt() else ry.toInt()
                    tx = nx.coerceIn(5, 995)
                    ty = ny.coerceIn(5, 995)
                }
            }
            if (action == "tap" && tgts.isEmpty() && tx >= 0 && ty >= 0) {
                action = "tap_xy"
            }
            GameMove(action, tgts, obj.optString("text").trim(), obj.optString("reason").trim(), tx, ty)
        } catch (_: Exception) {
            null
        }
    }

    fun askGeminiGameMove(
        key: String,
        appLabel: String,
        lines: List<String>,
        options: List<String>,
        screenshotBmp: Bitmap?
    ): GameMove? {
        val hasImg = screenshotBmp != null
        val prompt = """You are playing $appLabel (a language, math, puzzle, or quiz game) on Android.
Read the visible text and clickable options${if (hasImg) " AND inspect the attached screenshot carefully" else ""}.
Choose the SINGLE NEXT SAFE MOVE to play and advance the game accurately.
Rules:
- NEVER tap Buy, Super, Max, Free Trial, Upgrade, Shop, Subscribe, Watch Ad, Pay, UPI, Premium, or Delete.
- If it is a listening or speaking exercise ("listen", "speak this"), return {"action":"tap","targets":["Can't listen now"]} or "Can't speak now".
- If the screen is a tile-based equation builder (shows CLEAR + operator tiles like +, -, ×, ÷, = + number tiles, common in Matiks), inspect the screenshot for any pre-filled slots, then return {"action":"tap","targets":["tile1","tile2",...]} in exact tap order to complete a valid equation (e.g. ["20","×","4","=","80"]). Do NOT tap CLEAR unless wrong tiles are already selected.
- If there is a word-bank sentence translation (e.g. "इस वाक्य का अनुवाद करें" / "Translate this sentence"), return {"action":"tap","targets":["word1","word2",...]} with ALL required words in EXACT left-to-right order matching Clickable labels verbatim (NEVER return only 1 word when multiple words form the sentence!).
- If the screen is a MATCH THE PAIRS exercise (e.g. "शब्दों और फ़ोटो को मिलाएँ" / "Tap the matching pairs" / two columns of words), NEVER return only 1 word! Return ALL unmatched pairs (or 1 complete pair) as an EVEN-length array in exact pair order: {"action":"tap","targets":["Sport","खेल","hier","यहाँ"]}. Skip any greyed-out/already-matched tiles visible in the screenshot.
- If it is a multiple choice or math question with a readable clickable label, return {"action":"tap","targets":["exact option text"]}.
- If an answer is already selected and CHECK / CONTINUE / NEXT / START is ready, return {"action":"tap","targets":["CHECK"]} or ["CONTINUE"] or ["START"].
- If it requires typing into a text box, return {"action":"type","text":"answer"}.
${if (hasImg) "- IMPORTANT FOR CANVAS/IMAGE/CUSTOM BUTTONS: If clickable labels are missing OR unreliable, return {\"action\":\"tap_xy\",\"tap_xy\":[x,y],\"reason\":\"...\"} where x=0..1000 (left to right) and y=0..1000 (top to bottom) pointing to the exact center of the right answer/button on the screenshot!\n" else ""}- Return ONLY valid JSON: {"action":"tap|tap_xy|type|wait","targets":[],"text":"","tap_xy":null,"reason":"short note"}

Visible text:
${lines.take(45).joinToString("\n")}

Clickable labels:
${options.take(40).joinToString(" | ")}"""

        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (screenshotBmp != null) {
            try {
                val bos = ByteArrayOutputStream()
                screenshotBmp.compress(Bitmap.CompressFormat.JPEG, 68, bos)
                val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
            } catch (_: Exception) {}
        }
        val bodyBase = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))

        var lastErr = "No Gemini response"
        var lastCode = 0
        var saw404 = false
        var hardStop = false
        val attempted = HashSet<String>()
        lastGameAiHttpCode = 0

        fun tryModelMove(model: String): GameMove? {
            attempted.add(model)
            return try {
                val gc = JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 520)
                GeminiModels.applyThinkingConfig(gc, model)
                val body = JSONObject(bodyBase.toString()).put("generationConfig", gc)
                val conn = URL("${GeminiModels.BASE_URL}/models/$model:generateContent")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.connectTimeout = 4500; conn.readTimeout = 10000
                conn.setRequestProperty("x-goog-api-key", key)
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = conn.responseCode
                lastCode = code
                val resp = (if (code < 300) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                conn.disconnect()
                if (code in 200..299) {
                    val txt = JSONObject(resp).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")?.trim().orEmpty()
                    val parsed = parseGameMoveJson(txt)
                    if (parsed != null) {
                        GeminiModels.rememberSuccess(key, model)
                        lastGameAiHttpCode = code
                        lastGameAiModel = model
                        lastGameAiError = "OK ($model)"
                        return parsed
                    }
                    lastErr = "Bad JSON ($model)"
                } else {
                    lastErr = GeminiModels.summarizeApiError(code, resp, key, model)
                    if (code == 404) saw404 = true
                    if (code == 400 || code == 401 || code == 403) hardStop = true
                    if (code == 429 && (lastErr.contains("limit: 0", ignoreCase = true) || lastErr.contains("billing", ignoreCase = true))) hardStop = true
                }
                null
            } catch (e: Exception) {
                lastErr = "Net err: ${(e.message ?: e.javaClass.simpleName).take(32)}"
                null
            }
        }

        for (model in GeminiModels.getCandidates(key).take(3)) {
            tryModelMove(model)?.let { return it }
            if (hardStop) break
        }
        if (!hardStop && saw404) {
            val fresh = GeminiModels.discoverModels(key).filter { it !in attempted }
            if (fresh.isNotEmpty()) {
                for (model in fresh.take(2)) {
                    tryModelMove(model)?.let { return it }
                    if (hardStop) break
                }
            } else if (GeminiModels.lastDiscoveryError.isNotBlank()) {
                lastErr = GeminiModels.lastDiscoveryError
            }
        }
        lastGameAiHttpCode = lastCode
        lastGameAiError = lastErr
        return null
    }
}
