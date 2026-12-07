package com.agydroid.app.agent

import com.agydroid.app.data.model.BrainTier
import com.agydroid.app.data.model.LlmConfig
import com.agydroid.app.data.model.LlmProvider
import com.agydroid.app.data.model.MarkdownSkill
import com.agydroid.app.data.model.StepTrace
import com.agydroid.app.data.model.ToolCallSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AgentPlanResult(
    val replyText: String,
    val toolCalls: List<ToolCallSpec>,
    val done: Boolean = true,
    val brainTier: BrainTier = BrainTier.TIER1_OFFLINE_ENGINE,
    val showBrainSetupCard: Boolean = false,
    val answerSource: String? = null,
    val openInBraveQuery: String? = null,
    val thought: String = ""
)

class LlmAgentClient(
    private val onDeviceLlm: OnDeviceLlmEngine,
    private val webAnswerEngine: WebAnswerEngine = WebAnswerEngine()
) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun testConnection(config: LlmConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            when (config.provider) {
                LlmProvider.OFFLINE_LOCAL -> {
                    if (!onDeviceLlm.isModelAvailable(config.offlineModelPath)) {
                        error("No .task / .litertlm model found at ${config.offlineModelPath.ifBlank { "<unset>" }}")
                    }
                    val resp = onDeviceLlm.generateResponse(
                        config.offlineModelPath,
                        "Reply with exactly: OFFLINE_OK"
                    ).getOrThrow()
                    "Offline Model Ready: ${resp.take(40)}"
                }
                LlmProvider.GEMINI -> {
                    if (config.apiKey.isBlank()) error("Enter your Google Gemini API key first")
                    val raw = callGemini(config, "Reply with JSON: {\"status\":\"ok\"}", "ping", enableSearch = false)
                    "Gemini Connected (${config.modelName}): ${raw.take(60)}"
                }
                LlmProvider.OPENAI_COMPAT -> {
                    if (config.apiKey.isBlank()) error("Enter your API key first")
                    val raw = callOpenAiCompat(config, "Reply with JSON: {\"status\":\"ok\"}", "ping")
                    "Endpoint Connected (${config.modelName}): ${raw.take(60)}"
                }
            }
        }
    }

    suspend fun planStep(
        userGoal: String,
        config: LlmConfig,
        agentsRules: String,
        matchedSkill: MarkdownSkill?,
        allSkills: List<MarkdownSkill>,
        screenContext: String,
        foregroundPackage: String,
        priorTraces: List<StepTrace>
    ): AgentPlanResult = withContext(Dispatchers.IO) {
        // Tier 1: Built-in instant offline command router (only on Turn 1)
        if (priorTraces.isEmpty()) {
            val local = LocalCommandEngine.tryRoute(userGoal, matchedSkill)
            if (local.matched) {
                return@withContext AgentPlanResult(
                    replyText = local.replyText,
                    toolCalls = local.toolCalls,
                    done = true,
                    brainTier = BrainTier.TIER1_OFFLINE_ENGINE,
                    showBrainSetupCard = local.showBrainSetupCard
                )
            }
        }

        val systemPrompt = buildSystemPrompt(agentsRules, matchedSkill)
        val turnPrompt = buildString {
            appendLine("User Goal: $userGoal")
            appendLine("Current Foreground App: $foregroundPackage")
            if (priorTraces.isNotEmpty()) {
                appendLine("\nCompleted Steps So Far:")
                priorTraces.forEach { t ->
                    appendLine("- #${t.stepIndex} ${t.toolName} (${if (t.success) "OK" else "ERR"}): ${t.detail}")
                }
            }
            if (screenContext.isNotBlank()) {
                appendLine("\nCurrent Screen Accessibility Tree:")
                appendLine(screenContext.take(3500))
            }
        }

        // Tier 2: On-Device Local LLM (.task / .litertlm)
        val useOfflineModel = config.provider == LlmProvider.OFFLINE_LOCAL ||
            (config.apiKey.isBlank() && onDeviceLlm.isModelAvailable(config.offlineModelPath))

        if (useOfflineModel && onDeviceLlm.isModelAvailable(config.offlineModelPath)) {
            val combinedPrompt = "$systemPrompt\n\n$turnPrompt"
            val localResult = onDeviceLlm.generateResponse(config.offlineModelPath, combinedPrompt)
            localResult.onSuccess { raw ->
                return@withContext runCatching {
                    parsePlanJson(raw, BrainTier.TIER2_LOCAL_LLM)
                }.getOrElse {
                    AgentPlanResult(
                        replyText = raw.trim(),
                        toolCalls = emptyList(),
                        done = true,
                        brainTier = BrainTier.TIER2_LOCAL_LLM
                    )
                }
            }
        }

        // Tier 3: Cloud LLM (Gemini with Google Search Grounding / OpenAI-Compatible)
        var cloudErrorMsg: String? = null
        if (config.apiKey.isNotBlank() && config.provider != LlmProvider.OFFLINE_LOCAL) {
            val cloudResult = runCatching {
                val raw = when (config.provider) {
                    LlmProvider.GEMINI -> {
                        runCatching {
                            callGemini(config, systemPrompt, turnPrompt, enableSearch = true)
                        }.getOrElse {
                            callGemini(config, systemPrompt, turnPrompt, enableSearch = false)
                        }
                    }
                    LlmProvider.OPENAI_COMPAT -> callOpenAiCompat(config, systemPrompt, turnPrompt)
                    LlmProvider.OFFLINE_LOCAL -> error("Offline mode")
                }
                runCatching {
                    parsePlanJson(raw, BrainTier.TIER3_CLOUD_LLM)
                }.getOrElse {
                    AgentPlanResult(
                        replyText = raw.trim(),
                        toolCalls = emptyList(),
                        done = true,
                        brainTier = BrainTier.TIER3_CLOUD_LLM
                    )
                }
            }
            if (cloudResult.isSuccess) {
                return@withContext cloudResult.getOrThrow()
            } else {
                cloudErrorMsg = cloudResult.exceptionOrNull()?.message
            }
        }

        // Priority 3: Keyless Wikipedia / DuckDuckGo In-App Answer Engine
        val webAnswer = webAnswerEngine.lookupAnswer(userGoal)
        if (webAnswer != null) {
            return@withContext AgentPlanResult(
                replyText = webAnswer.summary,
                toolCalls = emptyList(),
                done = true,
                brainTier = BrainTier.TIER1_OFFLINE_ENGINE,
                answerSource = webAnswer.sourceLabel
            )
        }

        // Priority 4: Graceful verbal fallback + manual 1-tap "Open in Brave" chip (never auto-launches Brave)
        val fallback = LocalCommandEngine.buildHelpfulFallback(userGoal, allSkills)
        val finalReply = if (!cloudErrorMsg.isNullOrBlank()) {
            "Gemini (${config.modelName}) error: $cloudErrorMsg\n\n${fallback.replyText}"
        } else {
            fallback.replyText
        }
        return@withContext AgentPlanResult(
            replyText = finalReply,
            toolCalls = emptyList(),
            done = true,
            brainTier = BrainTier.TIER1_OFFLINE_ENGINE,
            showBrainSetupCard = true,
            openInBraveQuery = fallback.openInBraveQuery
        )
    }

    private fun callGemini(
        config: LlmConfig,
        systemPrompt: String,
        userPrompt: String,
        enableSearch: Boolean = true
    ): String {
        val base = config.baseUrl.trimEnd('/')
        val url = "$base/models/${config.modelName}:generateContent?key=${config.apiKey}"

        val bodyJson = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
            }))
            if (enableSearch) {
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            }
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
                if (!enableSearch) {
                    put("responseMimeType", "application/json")
                }
            })
        }

        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        http.newCall(req).execute().use { resp ->
            val respStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $respStr")
            val root = JSONObject(respStr)
            return root.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        }
    }

    private fun callOpenAiCompat(config: LlmConfig, systemPrompt: String, userPrompt: String): String {
        val base = config.baseUrl.trimEnd('/')
        val url = "$base/chat/completions"

        val bodyJson = JSONObject().apply {
            put("model", config.modelName)
            put("temperature", 0.15)
            put("response_format", JSONObject().put("type", "json_object"))
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            })
        }

        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${config.apiKey}")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        http.newCall(req).execute().use { resp ->
            val respStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("HTTP ${resp.code}: $respStr")
            val root = JSONObject(respStr)
            return root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
        }
    }

    private fun parsePlanJson(raw: String, tier: BrainTier): AgentPlanResult {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val obj = JSONObject(cleaned)
        val thought = obj.optString("thought", "")
        val reply = obj.optString("reply", "Executing workflow step.")
        val done = obj.optBoolean("done", true)
        val callsArr = obj.optJSONArray("tool_calls") ?: JSONArray()
        val calls = buildList {
            for (i in 0 until callsArr.length()) {
                val item = callsArr.optJSONObject(i) ?: continue
                val tool = item.optString("tool").trim()
                if (tool.isNotEmpty()) {
                    add(
                        ToolCallSpec(
                            tool = tool,
                            args = item.optJSONObject("args") ?: JSONObject(),
                            sensitive = item.optBoolean("sensitive", isToolSensitiveByDefault(tool))
                        )
                    )
                }
            }
        }
        return AgentPlanResult(
            replyText = reply,
            toolCalls = calls,
            done = done || calls.isEmpty(),
            brainTier = tier,
            thought = thought
        )
    }

    private fun isToolSensitiveByDefault(tool: String): Boolean = when (tool) {
        "uninstall_app", "delete_file", "run_termux", "ui_click", "ui_long_click", "ui_input", "share_text", "set_alarm" -> true
        else -> false
    }

    private fun buildSystemPrompt(
        agentsRules: String,
        matchedSkill: MarkdownSkill?
    ): String {
        return buildString {
            appendLine("You are Jarvis, a full-capability Android ReAct task-automation agent.")
            appendLine("Respond ONLY with valid JSON:")
            appendLine("""{"thought": "brief reasoning", "done": false, "reply": "status for user", "tool_calls": [{"tool": "<name>", "sensitive": false, "args": {...}}]}""")
            appendLine()
            appendLine("Available tools:")
            appendLine("- list_installed_apps: {filter: string}")
            appendLine("- launch_app: {app: string}")
            appendLine("- call_contact: {target: string} (contact name or phone number; sensitive: true)")
            appendLine("- uninstall_app: {app: string} (sensitive: true)")
            appendLine("- open_app_info: {app: string}")
            appendLine("- run_termux: {command: string} (sensitive: true)")
            appendLine("- read_device_state: {}")
            appendLine("- list_files: {path: string}")
            appendLine("- delete_file: {path: string} (sensitive: true)")
            appendLine("- open_url: {url: string, prefer_brave: boolean}")
            appendLine("- share_text: {text: string, subject: string} (sensitive: true)")
            appendLine("- set_timer: {seconds: int, label: string}")
            appendLine("- set_alarm: {hour: int, minute: int, label: string} (sensitive: true)")
            appendLine("- open_settings: {panel: 'wifi'|'bluetooth'|'dnd'|'accessibility'|'overlay'|'battery'|'sound'|'display'|'apps'|'main'}")
            appendLine("- ui_inspect: {}")
            appendLine("- ui_click: {query: string}")
            appendLine("- ui_long_click: {query: string}")
            appendLine("- ui_input: {query: string, text: string} (sensitive: true)")
            appendLine("- ui_scroll: {direction: 'down'|'up'}")
            appendLine("- ui_swipe: {startX: float, startY: float, endX: float, endY: float, durationMs: long}")
            appendLine("- ui_global: {action: 'back'|'home'|'recents'}")
            appendLine("- wait_ms: {ms: int}")
            appendLine()
            appendLine("Global AGENTS.md Rules:")
            appendLine(agentsRules)
            if (matchedSkill != null) {
                appendLine()
                appendLine("Matched Skill (${matchedSkill.fileName}):")
                appendLine(matchedSkill.content)
            }
        }
    }
}
