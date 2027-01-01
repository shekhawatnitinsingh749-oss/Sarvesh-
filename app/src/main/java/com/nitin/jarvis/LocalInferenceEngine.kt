package com.nitin.jarvis

import org.json.JSONArray
import java.io.File

/**
 * On-device llama.cpp backend. No cloud/network fallback exists in this class.
 * Call load/generate from Dispatchers.IO or a background thread.
 */
class LlamaCppEngine : LocalInferenceEngine {
    @Volatile
    private var handle: Long = 0L

    @Volatile
    private var activeCtx: Int = 0

    override val isLoaded: Boolean
        get() = handle != 0L

    override val isNativeAvailable: Boolean
        get() = nativeReady

    override val contextSize: Int
        get() = activeCtx

    override suspend fun load(modelFile: File, contextSize: Int) {
        check(nativeReady) {
            "Local native engine (libsarvesh_llama.so) is not bundled in this build."
        }
        require(modelFile.isFile) { "GGUF model file not found" }
        require(contextSize in 512..2048) { "Context size must be between 512 and 2048" }
        check(!isLoaded) { "Model is already loaded" }
        val h = nativeLoadModel(modelFile.absolutePath, contextSize)
        check(h != 0L) { "llama.cpp could not load this model or create its context" }
        handle = h
        activeCtx = contextSize
    }

    override suspend fun generate(prompt: String, maxTokens: Int): String {
        check(isLoaded) { "Offline model is not loaded" }
        require(prompt.isNotBlank()) { "Prompt cannot be empty" }
        return nativeGenerate(handle, prompt, maxTokens.coerceIn(32, 384)).trim()
    }

    override fun close() {
        val h = handle
        handle = 0L
        activeCtx = 0
        if (h != 0L && nativeReady) {
            nativeRelease(h)
        }
    }

    private external fun nativeLoadModel(modelPath: String, contextSize: Int): Long
    private external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int): String
    private external fun nativeRelease(handle: Long)

    companion object {
        var nativeLoadError: String = ""
            private set

        val nativeReady: Boolean = try {
            System.loadLibrary("sarvesh_llama")
            nativeLoadError = ""
            true
        } catch (t: Throwable) {
            nativeLoadError = "${t.javaClass.simpleName}: ${t.message ?: "loadLibrary failed"}"
            false
        }

        // Singleton holder so both Chat UI and JarvisService share one loaded model in 6 GB RAM.
        @Volatile
        var shared: LlamaCppEngine? = null

        fun isReady(): Boolean = shared?.isLoaded == true

        fun unloadShared() {
            val e = shared
            shared = null
            try { e?.close() } catch (_: Exception) {}
        }

        fun formatChatPrompt(
            userQuery: String,
            lang: String,
            hist: JSONArray? = null,
            memoryContext: String = ""
        ): String {
            val langRule = when (lang) {
                "hi" -> "Hamesha shuddh saral Hindi (Devanagari) mein jawab do."
                "en" -> "Reply in clear, concise simple English."
                else -> "Reply in natural Hinglish (Roman script)."
            }
            val sb = StringBuilder()
            sb.append("<|im_start|>system\n")
            sb.append("Tum Sarvesh V${BuildConfig.VERSION_NAME} (Antigravity Edition) ho, Nitin ka offline-first Android AI agent. ")
            sb.append("Seedha, sahi aur chhota jawab do. Tumhare paas real StreakPilot game auto-player, Voice/Video/Image Creator, Plugins, Web Search, File Workspace aur VIP Alerts tools hain — game khelne se kabhi mana mat karo! ")
            sb.append("Kabhi jhoot mat kaho ki kaam ho chuka jab tak app na kare. Illegal hacking ya malware mein madad mat karo; legal lab (DVWA, TryHackMe, HackTheBox) batao. ")
            sb.append(langRule)
            if (memoryContext.isNotBlank()) {
                sb.append(" Local memory: ").append(memoryContext.take(300))
            }
            sb.append("<|im_end|>\n")

            if (hist != null) {
                val start = maxOf(0, hist.length() - 4)
                for (i in start until hist.length()) {
                    val h = hist.optJSONObject(i) ?: continue
                    val role = if (h.optString("role") == "assistant") "assistant" else "user"
                    val content = h.optString("content").trim().take(400)
                    if (content.isNotBlank()) {
                        sb.append("<|im_start|>").append(role).append("\n")
                        sb.append(content).append("<|im_end|>\n")
                    }
                }
            }

            sb.append("<|im_start|>user\n").append(userQuery.trim()).append("<|im_end|>\n")
            sb.append("<|im_start|>assistant\n")
            return sb.toString()
        }
    }
}
