package com.nitin.jarvis

import java.util.Locale

data class WakeResult(
    val accepted: Boolean,
    val command: String = "",
    val bareWake: Boolean = false,
    val reason: String = ""
)

/**
 * Strict Jarvis-style listening gate & Reel/Media Audio Guard.
 *
 * Prevents Sarvesh from:
 * 1) Muting/ducking Instagram Reels, YouTube, Spotify, or video playback via background SpeechRecognizer.
 * 2) Obeying speech coming from Reels, TV, or background people when not explicitly addressed.
 * 3) Executing random noise/fillers or stuck commandMode after timeouts.
 */
object VoiceGate {
    val MEDIA_APPS: Set<String> = setOf(
        "com.instagram.android",
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music",
        "com.spotify.music",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill",
        "com.netflix.mediaclient",
        "in.startv.hotstar",
        "com.amazon.avod.thirdpartyclient",
        "com.mxtech.videoplayer.ad",
        "org.videolan.vlc",
        "com.moj.short.video",
        "com.jio.media.jiobeats",
        "com.bsbportal.music",
        "com.snapchat.android"
    )

    // Strict start-of-utterance wake pattern:
    // Optional greeting + Sarvesh/Jarvis (allows "hey service" only with greeting prefix for Indian ASR)
    private val wakeStartRx = Regex(
        "^(?:(?:(?:hey|hello|hi|ok|okay|are|arey|sun|suno|oye|bhai|हेलो|हे|हाय|ओके|अरे|सुनो|सुन|ओये|भाई)\\s+){1,2}(?:sarvesh|sarwesh|servesh|sarvesha|sarvash|sirvesh|service|jarvis|सर्वेश|सरवेश|सर्वेस|जार्विस)|(?:sarvesh|sarwesh|servesh|sarvesha|sarvash|sirvesh|jarvis|सर्वेश|सरवेश|सर्वेस|जार्विस))(?:\\s*[,.:!?।-]+\\s*|\\s+|$)",
        RegexOption.IGNORE_CASE
    )

    private val noiseOnlyWords: Set<String> = setOf(
        "hm", "hmm", "hmmm", "uh", "um", "ah", "oh", "haan", "han", "ha", "haa",
        "haanji", "ok", "okay", "yes", "no", "nahi", "hi", "hello", "hey", "arre",
        "are", "ji", "जी", "हाँ", "हां", "हा", "अरे", "ओह", "हम्म"
    )

    fun isMediaApp(pkg: String): Boolean =
        pkg.isNotBlank() && pkg.lowercase(Locale.ROOT) in MEDIA_APPS

    /**
     * Returns true when background wake listening MUST stop completely so media/Reel audio
     * is never ducked/muted and background video voices are never executed.
     */
    fun shouldPauseBackgroundMic(
        isMusicActive: Boolean,
        foregroundPkg: String,
        mediaGuardEnabled: Boolean,
        commandMode: Boolean,
        voiceMode: Boolean
    ): Boolean {
        if (commandMode || voiceMode) return false
        if (!mediaGuardEnabled) return false
        return isMusicActive || isMediaApp(foregroundPkg)
    }

    /**
     * Strict Jarvis utterance gate.
     * - commandMode / voiceMode / activeFollowUp: user explicitly triggered or answered a question Sarvesh just asked.
     * - Passive background listening: ALWAYS requires start-of-utterance wake word unless alwaysAllowNoWake is true.
     */
    fun evaluateUtterance(
        rawText: String,
        commandMode: Boolean,
        voiceMode: Boolean,
        inFollowUp: Boolean,
        alwaysAllowNoWake: Boolean
    ): WakeResult {
        val text = rawText.trim()
        if (text.length < 2) return WakeResult(accepted = false, reason = "too_short")

        val low = text.lowercase(Locale.ROOT)
        val m = wakeStartRx.find(text)

        if (m != null) {
            val rest = text.substring(m.range.last + 1).trim(' ', ',', '.', '!', '?', '।', '-')
            return if (rest.length >= 2) {
                WakeResult(accepted = true, command = rest)
            } else {
                WakeResult(accepted = true, bareWake = true)
            }
        }

        // User explicitly tapped mic / orb OR Sarvesh just asked a follow-up question
        if (commandMode || voiceMode || inFollowUp) {
            // In passive follow-up, still reject single random noise grunts (unless answering yes/no/cancel in main parser)
            if (inFollowUp && !commandMode && !voiceMode && low.length < 2) {
                return WakeResult(accepted = false, reason = "followup_noise")
            }
            return WakeResult(accepted = true, command = text)
        }

        if (alwaysAllowNoWake) {
            // Even in explicit Always Listening mode, reject tiny 1-word grunts/TV interjections
            val tokens = low.replace(Regex("[,.!?।]"), " ").split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.size == 1 && tokens[0] in noiseOnlyWords) {
                return WakeResult(accepted = false, reason = "noise_word")
            }
            if (text.length < 4) {
                return WakeResult(accepted = false, reason = "always_too_short")
            }
            return WakeResult(accepted = true, command = text)
        }

        return WakeResult(accepted = false, reason = "missing_wake_prefix")
    }

    fun hasStartWakePrefix(text: String): Boolean = wakeStartRx.find(text.trim()) != null

    /**
     * Checks whether a spoken reply from Sarvesh warrants opening a short follow-up mic window
     * (only when Sarvesh actually asked a question or awaits a confirmation/draft).
     */
    fun shouldOpenFollowUp(
        sayText: String,
        explicitNeedsFollowUp: Boolean,
        hasPendingAction: Boolean
    ): Boolean {
        if (explicitNeedsFollowUp || hasPendingAction) return true
        val t = sayText.trim()
        return t.endsWith("?") || t.contains("bataiye", true) || t.contains("bhejun", true) ||
            t.contains("boliye", true) || t.contains("बोलिए") || t.contains("बताइए") || t.contains("भेजूँ")
    }
}
