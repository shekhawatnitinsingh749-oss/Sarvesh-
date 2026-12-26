package com.nitin.jarvis

import java.io.File

/**
 * Minimal lifecycle contract for a fully local language model.
 * Implementations must not call cloud APIs or silently fall back to a network service.
 */
interface LocalInferenceEngine {
    val isLoaded: Boolean
    suspend fun load(modelFile: File, contextSize: Int = 2048)
    suspend fun generate(prompt: String): String
    fun close()
}
