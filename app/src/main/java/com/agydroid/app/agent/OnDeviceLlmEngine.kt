package com.agydroid.app.agent

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Tier 2 — On-Device Local LLM Engine powered by MediaPipe GenAI / LiteRT-LM.
 * Loads .task or .litertlm models (e.g., Gemma / Qwen) from Documents/AgyDroid/models/.
 */
class OnDeviceLlmEngine(private val context: Context) {

    private var cachedModelPath: String? = null
    private var llmInference: LlmInference? = null

    fun isModelAvailable(modelPath: String): Boolean {
        if (modelPath.isBlank()) return false
        val file = File(modelPath)
        return file.exists() && file.isFile && file.length() > 0L
    }

    suspend fun generateResponse(modelPath: String, fullPrompt: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!isModelAvailable(modelPath)) {
                    error("Offline model file not found: $modelPath")
                }
                val engine = getOrCreateInference(modelPath)
                engine.generateResponse(fullPrompt)
            }
        }

    @Synchronized
    private fun getOrCreateInference(modelPath: String): LlmInference {
        if (cachedModelPath == modelPath && llmInference != null) {
            return llmInference!!
        }
        llmInference?.close()
        val options = LlmInference.LlmInferenceOptions.builder()
            .setModelPath(modelPath)
            .setMaxTokens(1024)
            .build()
        val instance = LlmInference.createFromOptions(context, options)
        cachedModelPath = modelPath
        llmInference = instance
        return instance
    }

    fun release() {
        runCatching { llmInference?.close() }
        llmInference = null
        cachedModelPath = null
    }
}
