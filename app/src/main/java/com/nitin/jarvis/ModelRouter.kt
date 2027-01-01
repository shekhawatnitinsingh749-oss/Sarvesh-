package com.nitin.jarvis

import java.util.Locale

enum class AiRouteTier {
    LOCAL_LLM,
    GEMINI_LITE,
    GEMINI_PRO,
    VISION_GEMINI,
    OFFLINE_FALLBACK
}

data class AiRouteDecision(
    val primary: AiRouteTier,
    val fallbacks: List<AiRouteTier>,
    val preferredGeminiModel: String,
    val maxOutputTokens: Int,
    val reason: String
)

/**
 * Modular Multi-Model Router (v3.0).
 * Picks optimal offline/local/cloud model tier based on task complexity, modality,
 * network availability, brain mode, and whether local Qwen2.5 GGUF is loaded.
 */
object ModelRouter {
    private val complexKeywords = listOf(
        "code", "kotlin", "python", "java", "javascript", "html", "css", "sql", "bug", "debug",
        "review", "refactor", "architecture", "algorithm", "explain", "compare", "research",
        "plan", "strategy", "analyze", "analysis", "multi-step", "step by step", "security",
        "audit", "vulnerability", "essay", "script", "contract", "debug", "compile", "error"
    )

    fun decide(
        query: String,
        brainMode: String,
        online: Boolean,
        hasApiKey: Boolean,
        localLlmLoaded: Boolean,
        hasImage: Boolean = false,
        hasFile: Boolean = false
    ): AiRouteDecision {
        val q = query.trim().lowercase(Locale.ROOT)
        val wordCount = q.split(Regex("\\s+")).filter { it.isNotBlank() }.size
        val isComplex = hasFile || wordCount >= 22 || complexKeywords.any { q.contains(it) }
        val canCloud = online && hasApiKey && brainMode != NetworkUtils.MODE_OFFLINE

        if (brainMode == NetworkUtils.MODE_OFFLINE) {
            return if (localLlmLoaded && !hasImage) {
                AiRouteDecision(
                    primary = AiRouteTier.LOCAL_LLM,
                    fallbacks = listOf(AiRouteTier.OFFLINE_FALLBACK),
                    preferredGeminiModel = "",
                    maxOutputTokens = 256,
                    reason = "Offline mode active → on-device Qwen2.5"
                )
            } else {
                AiRouteDecision(
                    primary = AiRouteTier.OFFLINE_FALLBACK,
                    fallbacks = emptyList(),
                    preferredGeminiModel = "",
                    maxOutputTokens = 0,
                    reason = if (hasImage) "Offline mode: image analysis needs optional Gemini key" else "Offline mode active (no GGUF loaded)"
                )
            }
        }

        if (hasImage) {
            return if (canCloud) {
                AiRouteDecision(
                    primary = AiRouteTier.VISION_GEMINI,
                    fallbacks = listOf(AiRouteTier.OFFLINE_FALLBACK),
                    preferredGeminiModel = GeminiModels.DEFAULT_MODELS[0],
                    maxOutputTokens = 2048,
                    reason = "Multimodal image input → Gemini Vision"
                )
            } else {
                AiRouteDecision(
                    primary = AiRouteTier.OFFLINE_FALLBACK,
                    fallbacks = emptyList(),
                    preferredGeminiModel = "",
                    maxOutputTokens = 0,
                    reason = "No internet/key for image Vision; falling back offline"
                )
            }
        }

        if (!canCloud) {
            return if (localLlmLoaded) {
                AiRouteDecision(
                    primary = AiRouteTier.LOCAL_LLM,
                    fallbacks = listOf(AiRouteTier.OFFLINE_FALLBACK),
                    preferredGeminiModel = "",
                    maxOutputTokens = 256,
                    reason = "Network/API key unavailable → local Qwen2.5"
                )
            } else {
                AiRouteDecision(
                    primary = AiRouteTier.OFFLINE_FALLBACK,
                    fallbacks = emptyList(),
                    preferredGeminiModel = "",
                    maxOutputTokens = 0,
                    reason = "Network/API key unavailable → built-in offline reply"
                )
            }
        }

        if (isComplex) {
            return AiRouteDecision(
                primary = AiRouteTier.GEMINI_PRO,
                fallbacks = buildList {
                    add(AiRouteTier.GEMINI_LITE)
                    if (localLlmLoaded) add(AiRouteTier.LOCAL_LLM)
                    add(AiRouteTier.OFFLINE_FALLBACK)
                },
                preferredGeminiModel = GeminiModels.DEFAULT_MODELS.getOrElse(2) { GeminiModels.DEFAULT_MODELS[0] },
                maxOutputTokens = 4096,
                reason = "Complex/coding/document query → high-quality Gemini with fallbacks"
            )
        }

        return AiRouteDecision(
            primary = AiRouteTier.GEMINI_LITE,
            fallbacks = buildList {
                if (localLlmLoaded) add(AiRouteTier.LOCAL_LLM)
                add(AiRouteTier.OFFLINE_FALLBACK)
            },
            preferredGeminiModel = GeminiModels.DEFAULT_MODELS[0],
            maxOutputTokens = 2048,
            reason = "Standard query → fast Gemini Lite with local fallback"
        )
    }
}
