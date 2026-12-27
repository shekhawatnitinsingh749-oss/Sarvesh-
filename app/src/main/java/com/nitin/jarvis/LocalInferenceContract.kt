package com.nitin.jarvis

import java.io.File

/**
 * Minimal lifecycle contract for a fully local language model.
 * Implementations must not call cloud APIs or silently fall back to a network service.
 */
interface LocalInferenceEngine {
    val isLoaded: Boolean
    val isNativeAvailable: Boolean
    val contextSize: Int
    suspend fun load(modelFile: File, contextSize: Int = 1536)
    suspend fun generate(prompt: String, maxTokens: Int = 192): String
    fun close()
}
