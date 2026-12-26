package com.nitin.jarvis

import java.io.File

/**
 * On-device llama.cpp backend. No cloud/network fallback exists in this class.
 * Call load/generate from Dispatchers.IO or Dispatchers.Default.
 */
class LlamaCppEngine : LocalInferenceEngine {
    private var handle: Long = 0L
    override val isLoaded: Boolean get() = handle != 0L

    override suspend fun load(modelFile: File, contextSize: Int) {
        require(modelFile.isFile) { "GGUF model file not found" }
        require(contextSize in 512..2048) { "Context size must be between 512 and 2048" }
        check(!isLoaded) { "Model is already loaded" }
        handle = nativeLoadModel(modelFile.absolutePath, contextSize)
        check(handle != 0L) { "llama.cpp could not load this model or create its context" }
    }

    override suspend fun generate(prompt: String): String {
        check(isLoaded) { "Offline model is not loaded" }
        require(prompt.isNotBlank()) { "Prompt cannot be empty" }
        return nativeGenerate(handle, prompt, 128)
    }

    override fun close() {
        if (handle != 0L) {
            nativeRelease(handle)
            handle = 0L
        }
    }

    private external fun nativeLoadModel(modelPath: String, contextSize: Int): Long
    private external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int): String
    private external fun nativeRelease(handle: Long)

    companion object {
        init { System.loadLibrary("sarvesh_llama") }
    }
}
