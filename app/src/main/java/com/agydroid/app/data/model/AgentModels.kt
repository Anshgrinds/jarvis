package com.agydroid.app.data.model

import org.json.JSONObject

enum class LlmProvider(val displayName: String, val defaultBaseUrl: String, val defaultModel: String) {
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.5-flash-lite"),
    OPENAI_COMPAT("OpenAI-Compatible", "https://api.openai.com/v1", "gpt-4o-mini"),
    OFFLINE_LOCAL("Offline AI Model", "", "local-litert-task")
}

enum class BrainTier(val badge: String) {
    TIER1_OFFLINE_ENGINE("TIER 1 • OFFLINE ENGINE"),
    TIER2_LOCAL_LLM("TIER 2 • ON-DEVICE LLM"),
    TIER3_CLOUD_LLM("TIER 3 • CLOUD LLM")
}

enum class ExecutionMode(val displayName: String, val description: String) {
    AUTONOMOUS("Autonomous", "Executes safe app & UI workflows immediately"),
    CONFIRM("Confirm", "Requests explicit approval before sensitive actions")
}

enum class WakeWordEngineType(val displayName: String) {
    ON_DEVICE_OPENWAKEWORD("openWakeWord (Offline ONNX / Local)"),
    PORCUPINE_JARVIS("Porcupine (BuiltInKeyword.JARVIS)")
}

data class LlmConfig(
    val provider: LlmProvider = LlmProvider.GEMINI,
    val apiKey: String = "",
    val baseUrl: String = LlmProvider.GEMINI.defaultBaseUrl,
    val modelName: String = LlmProvider.GEMINI.defaultModel,
    val offlineModelPath: String = "",
    val executionMode: ExecutionMode = ExecutionMode.AUTONOMOUS,
    val wakeWordEnabled: Boolean = false,
    val wakeWordEngine: WakeWordEngineType = WakeWordEngineType.ON_DEVICE_OPENWAKEWORD,
    val wakeWordSensitivity: Float = 0.55f,
    val autoStartOnBoot: Boolean = true,
    val lockScreenPrivacyEnabled: Boolean = true
)

data class MarkdownSkill(
    val fileName: String,
    val title: String,
    val description: String,
    val content: String,
    val isGlobalRules: Boolean = false,
    val requiresUnlock: Boolean = true,
    val hideScreenPreview: Boolean = false
)

data class ToolCallSpec(
    val tool: String,
    val args: JSONObject,
    val sensitive: Boolean = false
) {
    fun summary(): String = "$tool(${args})"
}

data class StepTrace(
    val stepIndex: Int,
    val toolName: String,
    val detail: String,
    val success: Boolean
)

data class AgentMessage(
    val id: Long = System.nanoTime(),
    val isUser: Boolean,
    val text: String,
    val matchedSkillName: String? = null,
    val brainTier: BrainTier? = null,
    val answerSource: String? = null,
    val openInBraveQuery: String? = null,
    val traces: List<StepTrace> = emptyList(),
    val pendingApprovalCalls: List<ToolCallSpec> = emptyList(),
    val showBrainSetupCard: Boolean = false
)
