package com.nitin.jarvis

import java.util.Locale

// Hinglish / Hindi ASR accuracy layer:
// Fixes frequent Android SpeechRecognizer mishearings on Indian accents and ranks top-5 candidates.
object VoiceFix {
    // Passed to RecognizerIntent.EXTRA_BIASING_STRINGS on Android 13+ (API 33+)
    val biasStrings: ArrayList<String> = arrayListOf(
        "Sarvesh", "Duolingo", "Matiks", "streak", "Spotify", "phonk",
        "WhatsApp", "SMS", "Claude", "ChatGPT", "Gemini", "Nano Banana",
        "Task Box", "sidebar", "Away Mode", "Auto-DM", "reply",
        "Apna", "WorkIndia", "Naukri", "email", "Gmail", "job", "dekho", "khana",
        "Ravi", "Rahul", "resume", "cover letter", "torch", "volume",
        "alarm", "timer", "routine", "File Desk", "Image Studio",
        "Voice Studio", "Creator Studio", "Plugin Store", "Bluetooth mic",
        "VIP", "Deep Male", "pitch", "audio", "video", "reel", "reels", "shorts",
        "Instagram", "YouTube", "gallery", "scroll", "auto scroll", "next reel",
        "scroll band", "upload", "post", "share", "Mummy", "Papa"
    )

    private val replacements: List<Pair<Regex, String>> = listOf(
        Regex("\\b(?:dualingo|duo\\s*lingo|do\\s*lingo|duelingo|dualing|dulingo)\\b", RegexOption.IGNORE_CASE) to "duolingo",
        Regex("(?:डुओ\\s*लिंगो|ड्यूओ\\s*लिंगो|ड्युओलिंगो|ड्यूलिनगो|ड्योलिंगो)") to "duolingo",
        Regex("\\b(?:matics|matix|mathiks|mathics|matik|matick|metiks|mætics)\\b", RegexOption.IGNORE_CASE) to "matiks",
        Regex("(?:मैटिक्स|मेटिक्स|मैटिक्स\\s*ऐप|मेटिकस)") to "matiks",
        Regex("\\b(?:strik|strick|streek|strike|strikes)\\b", RegexOption.IGNORE_CASE) to "streak",
        Regex("(?:स्ट्रीक|स्ट्राइक)") to "streak",
        Regex("\\b(?:work\\s+india|wark\\s*india|workindya)\\b", RegexOption.IGNORE_CASE) to "workindia",
        Regex("(?:वर्क\\s*इंडिया)") to "workindia",
        Regex("(?:अपना\\s*ऐप)") to "apna",
        Regex("(?:ई\\s*मेल|ईमेल|जीमेल)") to "email",
        Regex("\\b(?:bano\\s+banana|banano\\s+banana|naino\\s+banana|nano\\s+banan|nano\\s+banana\\s+to|nano\\s+banana\\s+too)\\b", RegexOption.IGNORE_CASE) to "nano banana 2",
        Regex("(?:नैनो\\s*बनाना|बनो\\s*बनाना|नानो\\s*बनाना)") to "nano banana",
        Regex("\\b(?:spotyfy|spotifi|spoti\\s*fy|spodify)\\b", RegexOption.IGNORE_CASE) to "spotify",
        Regex("(?:स्पॉटिफाई|स्पॉटीफाई|स्पोटीफाई)") to "spotify",
        Regex("\\b(?:funk|phonek|fhonk|phonks|ponk)\\b", RegexOption.IGNORE_CASE) to "phonk",
        Regex("(?:फोनक|फोंक|फंक)") to "phonk",
        Regex("\\b(?:instragram|instgram|instagrm|insta\\s*gram)\\b", RegexOption.IGNORE_CASE) to "instagram",
        Regex("(?:इंस्टाग्राम|इन्सटाग्राम|इंस्टा\\s*ग्राम)") to "instagram",
        Regex("\\b(?:utube|you\\s*tube|yutube|yotube)\\b", RegexOption.IGNORE_CASE) to "youtube",
        Regex("(?:यूट्यूब|यू\\s*ट्यूब)") to "youtube",
        Regex("\\b(?:rils|reals|reles)\\b", RegexOption.IGNORE_CASE) to "reels",
        Regex("(?:रील्स|रिल्स)") to "reels",
        Regex("(?:शॉर्ट्स|शोट्स)") to "shorts",
        Regex("\\b(?:galery|galry|gellery|gallary)\\b", RegexOption.IGNORE_CASE) to "gallery",
        Regex("(?:गैलरी|गेलरी)") to "gallery",
        Regex("\\b(?:skrol|scrol|iskrol)\\b", RegexOption.IGNORE_CASE) to "scroll",
        Regex("(?:स्क्रॉल|स्क्रोल)") to "scroll",
        Regex("(?:अपलोड)") to "upload",
        Regex("\\b(?:side\\s+bar|said\\s+bar|saidbar)\\b", RegexOption.IGNORE_CASE) to "sidebar",
        Regex("(?:साइड\\s*बार)") to "sidebar",
        Regex("\\b(?:task\\s*box|tusk\\s+box|task\\s+boks)\\b", RegexOption.IGNORE_CASE) to "task box",
        Regex("(?:टास्क\\s*बॉक्स)") to "task box",
        Regex("\\b(?:whatsup|watsapp|what's\\s+app|wats\\s+app)\\b", RegexOption.IGNORE_CASE) to "whatsapp",
        Regex("\\b(?:clod|claud)\\b", RegexOption.IGNORE_CASE) to "claude",
        Regex("\\bcloud\\s+(?=se|mein|me|par|pe|app|open|khol)", RegexOption.IGNORE_CASE) to "claude ",
        Regex("\\b(?:sarwesh|servesh|sarvash|sarvesha|sirvesh)\\b", RegexOption.IGNORE_CASE) to "sarvesh",
        Regex("(?:सर्वेश|सरवेश|सर्वेस)") to "sarvesh",
        Regex("\\b(?:daily\\s*ly|dailly|daly)\\b", RegexOption.IGNORE_CASE) to "daily"
    )

    private val domainHints = setOf(
        "sarvesh", "duolingo", "matiks", "streak", "spotify", "phonk",
        "whatsapp", "sms", "claude", "chatgpt", "gemini", "banana", "nano",
        "apna", "workindia", "naukri", "email", "gmail", "job", "dekho", "khana",
        "sidebar", "task box", "task", "away", "reply", "jawab", "torch",
        "volume", "alarm", "timer", "battery", "resume", "note", "notes",
        "routine", "call", "message", "msg", "kholo", "bhejo", "khelo", "khel",
        "instagram", "youtube", "reel", "reels", "shorts", "gallery", "scroll",
        "upload", "post", "share", "band", "ruko", "next"
    )

    fun normalize(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return s
        for ((rx, rep) in replacements) {
            s = rx.replace(s, rep)
        }
        return s.replace(Regex("\\s+"), " ").trim()
    }

    // Ranks all recognition candidates (top 5 from SpeechRecognizer) instead of blindly trusting index 0
    fun pickBestCandidate(candidates: List<String>, wakeRx: Regex? = null, strictWake: Boolean = false): String {
        if (candidates.isEmpty()) return ""
        if (strictWake) {
            for (raw in candidates) {
                val cleaned = normalize(raw)
                if (cleaned.isNotBlank() && VoiceGate.hasStartWakePrefix(cleaned)) {
                    return cleaned
                }
            }
            return normalize(candidates[0])
        }
        var bestText = normalize(candidates[0])
        var bestScore = Int.MIN_VALUE

        for ((idx, raw) in candidates.withIndex()) {
            val cleaned = normalize(raw)
            if (cleaned.isBlank()) continue
            val low = cleaned.lowercase(Locale.ROOT)
            var score = (candidates.size - idx) * 2 // preserve slight preference for ASR rank 0
            if (wakeRx != null && wakeRx.containsMatchIn(cleaned)) score += 12
            for (h in domainHints) {
                if (low.contains(h)) score += 5
            }
            if (score > bestScore) {
                bestScore = score
                bestText = cleaned
            }
        }
        return bestText
    }
}
