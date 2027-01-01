package com.nitin.jarvis

import android.content.Context
import java.util.concurrent.atomic.AtomicInteger

// Tracks short-term conversational memory so Sarvesh understands human follow-ups like:
// "usko call karo", "wahi message SMS par bhejo", "thoda aur badhao", "wahi app kholo"
object ContextTracker {
    @Volatile var lastContact: String = ""
    @Volatile var lastNumber: String = ""
    @Volatile var lastMessageText: String = ""
    @Volatile var lastMessageChannel: String = "whatsapp"
    @Volatile var lastVolume: Int = -1
    @Volatile var lastApp: String = ""
    @Volatile var lastAiPrompt: String = ""
    @Volatile var lastUpdatedAt: Long = 0L

    private val ackCounter = AtomicInteger(0)

    fun recordContact(name: String, number: String = "") {
        if (name.isNotBlank()) lastContact = name.trim()
        if (number.isNotBlank()) lastNumber = number.trim()
        lastUpdatedAt = System.currentTimeMillis()
    }

    fun recordMessage(target: String, text: String, channel: String, number: String = "") {
        recordContact(target, number)
        if (text.isNotBlank()) lastMessageText = text.trim()
        lastMessageChannel = channel
    }

    fun recordVolume(level: Int) {
        lastVolume = level.coerceIn(0, 100)
        lastUpdatedAt = System.currentTimeMillis()
    }

    fun recordApp(appName: String) {
        if (appName.isNotBlank()) lastApp = appName.trim()
        lastUpdatedAt = System.currentTimeMillis()
    }

    fun recordAiPrompt(app: String, prompt: String) {
        if (app.isNotBlank()) lastApp = app.trim()
        if (prompt.isNotBlank()) lastAiPrompt = prompt.trim()
        lastUpdatedAt = System.currentTimeMillis()
    }

    fun clear() {
        lastContact = ""
        lastNumber = ""
        lastMessageText = ""
        lastMessageChannel = "whatsapp"
        lastVolume = -1
        lastApp = ""
        lastAiPrompt = ""
        lastUpdatedAt = 0L
    }

    fun summary(c: Context): String {
        val parts = ArrayList<String>()
        if (lastContact.isNotBlank()) parts.add("Last contact: $lastContact")
        if (lastApp.isNotBlank()) parts.add("Last app: $lastApp")
        if (lastVolume >= 0) parts.add("Last volume: $lastVolume%")
        val mem = MemoryStore.contextSummary(c)
        if (mem.isNotBlank()) parts.add(mem)
        return parts.joinToString(". ")
    }

    // Varied natural human-like acknowledgments instead of repeating one robotic line
    fun humanAck(lang: String, userName: String = "", kind: String = "ok"): String {
        val i = ackCounter.getAndIncrement()
        val nm = if (userName.isNotBlank()) " $userName" else ""
        return when (lang) {
            "hi" -> when (kind) {
                "done" -> listOf("हो गया$nm!", "जी$nm, कर दिया।", "बिल्कुल, काम पूरा हुआ।", "ठीक है$nm, हो गया।")[i % 4]
                else -> listOf("ठीक है$nm।", "जी$nm, अभी करता हूँ।", "बिल्कुल$nm।", "समझ गया$nm।")[i % 4]
            }
            "en" -> when (kind) {
                "done" -> listOf("Done$nm!", "All set$nm.", "Got it done for you.", "Finished$nm!")[i % 4]
                else -> listOf("Sure$nm.", "Got it, on it.", "Right away$nm.", "Sounds good.")[i % 4]
            }
            else -> when (kind) {
                "done" -> listOf("Ho gaya$nm!", "Bilkul, kar diya$nm.", "Done$nm, set hai.", "Kaam poora hua$nm!")[i % 4]
                else -> listOf("Theek hai$nm.", "Bilkul, abhi karta hoon.", "Samajh gaya$nm.", "Haan ji, done.")[i % 4]
            }
        }
    }
}
