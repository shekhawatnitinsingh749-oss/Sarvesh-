package com.nitin.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

data class VoicePreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val pitch: Float,
    val rate: Float,
    val preferMale: Boolean,
    val preferLang: String = "" // empty = keep user's current lang
)

// Shared voice personality & pitch/rate configuration for MainActivity, JarvisService, VoiceStudioActivity & CreatorStudioActivity.
object VoicePresets {
    val ALL: List<VoicePreset> = listOf(
        VoicePreset("deep_male", "Deep Male", "Bhari, confident assistant awaaz", 0.80f, 0.96f, true),
        VoicePreset("warm_classic", "Warm Classic", "Natural dostana Sarvesh tone", 0.94f, 1.00f, true),
        VoicePreset("clear_hindi", "Clear Hindi", "Saaf, dheemi Hindi ucharan", 1.00f, 0.88f, false, "hi"),
        VoicePreset("news_anchor", "News Anchor", "Tez, sharp crisp briefings", 0.92f, 1.12f, true),
        VoicePreset("calm_guide", "Calm Guide", "Shant aur soft late-night voice", 1.04f, 0.84f, false),
        VoicePreset("energetic", "Energetic", "High-energy upbeat host tone", 1.12f, 1.10f, false)
    )

    fun clampPitch(v: Float): Float = v.coerceIn(0.70f, 1.35f)
    fun clampRate(v: Float): Float = v.coerceIn(0.60f, 1.40f)

    fun byId(id: String): VoicePreset? = ALL.firstOrNull { it.id == id }

    // Pure JVM-testable voice tone matcher from spoken Hinglish/English phrase
    fun findPresetFromSpeech(raw: String): VoicePreset? {
        val l = raw.lowercase(Locale.ROOT)
        return when {
            l.contains("deep male") || l.contains("bhari") || l.contains("heavy male") || l.contains("male voice") || l.contains("mard") -> byId("deep_male")
            l.contains("warm") || l.contains("classic") || l.contains("natural") -> byId("warm_classic")
            l.contains("clear hindi") || l.contains("saaf hindi") -> byId("clear_hindi")
            l.contains("anchor") || l.contains("news") || l.contains("sharp") -> byId("news_anchor")
            l.contains("calm") || l.contains("soft") || l.contains("shant") || l.contains("dhimi") -> byId("calm_guide")
            l.contains("energetic") || l.contains("josh") || l.contains("fast") -> byId("energetic")
            else -> null
        }
    }

    fun savedPitch(c: Context): Float = clampPitch(c.getSharedPreferences("j", Context.MODE_PRIVATE).getFloat("pitch", 0.96f))
    fun savedRate(c: Context): Float = clampRate(c.getSharedPreferences("j", Context.MODE_PRIVATE).getFloat("rate", 1.0f))
    fun savedPresetId(c: Context): String = c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("voice_preset", "warm_classic") ?: "warm_classic"

    fun savePreset(c: Context, preset: VoicePreset) {
        val sp = c.getSharedPreferences("j", Context.MODE_PRIVATE)
        val ed = sp.edit()
            .putString("voice_preset", preset.id)
            .putFloat("pitch", clampPitch(preset.pitch))
            .putFloat("rate", clampRate(preset.rate))
        if (preset.preferLang.isNotBlank()) ed.putString("lang", preset.preferLang)
        ed.apply()
    }

    fun isLikelyMaleVoiceName(name: String): Boolean {
        val l = name.lowercase(Locale.ROOT)
        // Common Google TTS Indian/English male identifiers
        return l.contains("-hie-") || l.contains("-hid-") || l.contains("-ene-") ||
            l.contains("-end-") || l.contains("male") || l.contains("ravi") ||
            l.contains("prabhat") || l.contains("madhur") || l.contains("arnab")
    }

    fun rankVoices(voices: Collection<Voice>, lang: String, preferMale: Boolean = false): List<Voice> {
        val want = if (lang == "hi") "hi" else "en"
        return voices.filter { it.locale.language == want }
            .sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { preferMale && isLikelyMaleVoiceName(it.name) }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )
    }

    fun applyTts(
        c: Context,
        tts: TextToSpeech,
        langOverride: String? = null,
        pitchOverride: Float? = null,
        rateOverride: Float? = null
    ): Boolean {
        val sp = c.getSharedPreferences("j", Context.MODE_PRIVATE)
        val lg = langOverride ?: (sp.getString("lang", "hi") ?: "hi")
        val preset = byId(savedPresetId(c))
        val savedVoice = sp.getString("voice_$lg", "") ?: ""
        val pitch = clampPitch(pitchOverride ?: savedPitch(c))
        val rate = clampRate(rateOverride ?: savedRate(c))

        val wantLocale = if (lg == "hi") Locale("hi", "IN") else Locale("en", "IN")
        val r = tts.setLanguage(wantLocale)
        val missing = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED
        if (langOverride == null) sp.edit().putBoolean("hiMissing", lg == "hi" && missing).apply()
        if (missing) {
            if (tts.setLanguage(Locale("en", "IN")) < TextToSpeech.LANG_AVAILABLE) {
                tts.setLanguage(Locale.US)
            }
        } else {
            try {
                val ranked = rankVoices(tts.voices ?: emptySet(), lg, preset?.preferMale == true)
                val chosen = ranked.firstOrNull { it.name == savedVoice } ?: ranked.firstOrNull()
                if (chosen != null) tts.voice = chosen
            } catch (_: Exception) {}
        }
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
        return missing
    }
}
