package com.nitin.jarvis

import java.io.File

/**
 * Local-only inference boundary. No network/cloud fallback is permitted.
 * The UI must not show AI as ready until a real native backend loads the GGUF.
 */
interface LocalInferenceEngine{
 val isLoaded:Boolean
 suspend fun load(modelFile:File,contextSize:Int=2048)
 suspend fun generate(prompt:String):String
 fun close()
}

/**
 * Explicit stub until llama.cpp Android JNI/CMake artifacts are integrated.
 * It fails clearly rather than simulating offline answers.
 */
class LlamaCppEngine:LocalInferenceEngine{
 override val isLoaded=false
 override suspend fun load(modelFile:File,contextSize:Int){
  require(modelFile.isFile){"GGUF model file not found"}
  require(contextSize in 512..2048){"Context must be 512–2048 for the initial 6 GB device profile"}
  throw UnsupportedOperationException("Native llama.cpp library is not packaged yet. Model file is ready, but offline inference is not active.")
 }
 override suspend fun generate(prompt:String):String=error("Offline model is not loaded.")
 override fun close()=Unit
}
