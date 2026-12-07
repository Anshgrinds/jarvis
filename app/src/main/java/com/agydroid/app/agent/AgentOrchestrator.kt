package com.agydroid.app.agent

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import com.agydroid.app.automation.AgyAccessibilityService
import com.agydroid.app.automation.AppIntentExecutor
import com.agydroid.app.automation.FloatingOverlayService
import com.agydroid.app.data.model.AgentMessage
import com.agydroid.app.data.model.BrainTier
import com.agydroid.app.data.model.ExecutionMode
import com.agydroid.app.data.model.StepTrace
import com.agydroid.app.data.model.ToolCallSpec
import com.agydroid.app.data.storage.MarkdownSkillStore
import com.agydroid.app.data.storage.SecureConfigStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.util.Locale

class AgentOrchestrator(
    private val context: Context,
    private val configStore: SecureConfigStore,
    private val skillStore: MarkdownSkillStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val onDeviceLlm = OnDeviceLlmEngine(context.applicationContext)
    private val llmClient = LlmAgentClient(onDeviceLlm)
    private val intentExecutor = AppIntentExecutor(context)

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    suspend fun testBrainConnection(): Result<String> =
        llmClient.testConnection(configStore.config.value)

    fun openQueryInBrave(query: String) {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        intentExecutor.openUrl("https://search.brave.com/search?q=$encoded", preferBrave = true)
    }

    fun speakText(text: String) {
        if (!ttsReady) return
        tts?.speak(text.take(300), TextToSpeech.QUEUE_FLUSH, null, "jarvis_chat_tts")
    }

    private var activeExecutionJob: Job? = null
    private var pendingGoalForResume: String? = null
    private var pendingTracesForResume: MutableList<StepTrace> = mutableListOf()

    private val _messages = MutableStateFlow(
        listOf(
            AgentMessage(
                isUser = false,
                text = "Jarvis ready. Type or dictate any multi-step task (e.g., \"Uninstall <app>\", \"Open Settings and check battery\", or \"Run Study Mode\")."
            )
        )
    )
    val messages: StateFlow<List<AgentMessage>> = _messages.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    init {
        FloatingOverlayService.onEmergencyStop = {
            cancelRunningAutomation()
        }
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.getDefault()
                ttsReady = true
            }
        }
    }

    fun submitCommand(prompt: String, autoSpeakInApp: Boolean = true) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || _isBusy.value) return

        _messages.update { it + AgentMessage(isUser = true, text = trimmed) }
        runReActLoop(goal = trimmed, initialTraces = mutableListOf(), autoSpeak = autoSpeakInApp)
    }

    fun approvePendingCalls(messageId: Long) {
        val msg = _messages.value.firstOrNull { it.id == messageId } ?: return
        val calls = msg.pendingApprovalCalls
        if (calls.isEmpty()) return

        _messages.update { list ->
            list.map { if (it.id == messageId) it.copy(pendingApprovalCalls = emptyList()) else it }
        }

        _isBusy.value = true
        activeExecutionJob = scope.launch {
            try {
                val traces = pendingTracesForResume
                val executed = executeCalls(calls, startIndex = traces.size)
                traces.addAll(executed)

                val goal = pendingGoalForResume
                if (goal != null && configStore.config.value.apiKey.isNotBlank()) {
                    delay(700L)
                    runReActLoopInternal(goal = goal, accumulatedTraces = traces)
                } else {
                    _messages.update {
                        it + AgentMessage(
                            isUser = false,
                            text = "Approved actions completed.",
                            matchedSkillName = msg.matchedSkillName,
                            traces = traces.toList()
                        )
                    }
                }
            } finally {
                hideOverlay()
                _isBusy.value = false
            }
        }
    }

    fun cancelRunningAutomation() {
        activeExecutionJob?.cancel()
        activeExecutionJob = null
        pendingGoalForResume = null
        pendingTracesForResume.clear()
        hideOverlay()
        _isBusy.value = false
    }

    private fun runReActLoop(goal: String, initialTraces: MutableList<StepTrace>, autoSpeak: Boolean = true) {
        _isBusy.value = true
        activeExecutionJob = scope.launch {
            try {
                runReActLoopInternal(goal, initialTraces, autoSpeak)
            } catch (_: CancellationException) {
                _messages.update {
                    it + AgentMessage(isUser = false, text = "Automation stopped by user.")
                }
            } finally {
                hideOverlay()
                _isBusy.value = false
            }
        }
    }

    private suspend fun runReActLoopInternal(
        goal: String,
        accumulatedTraces: MutableList<StepTrace>,
        autoSpeak: Boolean = true
    ) {
        val cfg = configStore.config.value
        val matchedSkill = skillStore.matchSkillForQuery(goal)
        val allSkills = skillStore.skills.value
        var lastReply = "Done."
        var lastTier = BrainTier.TIER1_OFFLINE_ENGINE
        var showSetupCard = false
        var answerSource: String? = null
        var openInBraveQuery: String? = null

        for (turn in 1..MAX_REACT_TURNS) {
            showOverlay("Reasoning (Turn $turn/$MAX_REACT_TURNS)...")
            val accessibility = AgyAccessibilityService.instance
            val screenSnapshot = accessibility?.dumpUiTreeSummary() ?: ""
            val fgPkg = accessibility?.currentPackageName() ?: "Unknown"

            val plan = llmClient.planStep(
                userGoal = goal,
                config = cfg,
                agentsRules = skillStore.agentsRules.value,
                matchedSkill = matchedSkill,
                allSkills = allSkills,
                screenContext = screenSnapshot,
                foregroundPackage = fgPkg,
                priorTraces = accumulatedTraces
            )
            lastReply = plan.replyText
            lastTier = plan.brainTier
            showSetupCard = showSetupCard || plan.showBrainSetupCard
            answerSource = plan.answerSource ?: answerSource
            openInBraveQuery = plan.openInBraveQuery ?: openInBraveQuery

            val hasSensitive = plan.toolCalls.any { it.sensitive }
            if (cfg.lockScreenPrivacyEnabled &&
                PrivacyGuard.isDeviceLocked(context) &&
                PrivacyGuard.classifyToolCalls(plan.toolCalls) == PrivacyTier.PRIVATE
            ) {
                _messages.update {
                    it + AgentMessage(
                        isUser = false,
                        text = "Authentication required to continue. Unlock your phone to run private actions.",
                        brainTier = lastTier
                    )
                }
                return
            }

            if (cfg.executionMode == ExecutionMode.CONFIRM && hasSensitive && plan.toolCalls.isNotEmpty()) {
                pendingGoalForResume = if (plan.done) null else goal
                pendingTracesForResume = accumulatedTraces
                _messages.update {
                    it + AgentMessage(
                        isUser = false,
                        text = "${plan.replyText}\n\nConfirm Mode is active. Approve ${plan.toolCalls.size} sensitive action(s)?",
                        matchedSkillName = matchedSkill?.fileName,
                        brainTier = lastTier,
                        answerSource = answerSource,
                        openInBraveQuery = openInBraveQuery,
                        traces = accumulatedTraces.toList(),
                        pendingApprovalCalls = plan.toolCalls,
                        showBrainSetupCard = showSetupCard
                    )
                }
                return
            }

            if (plan.toolCalls.isNotEmpty()) {
                val stepTraces = executeCalls(plan.toolCalls, startIndex = accumulatedTraces.size)
                accumulatedTraces.addAll(stepTraces)
            }

            if (plan.done || plan.toolCalls.isEmpty() || lastTier == BrainTier.TIER1_OFFLINE_ENGINE) {
                break
            }

            // Allow target app/dialog UI to settle before next Accessibility observation
            delay(800L)
        }

        _messages.update {
            it + AgentMessage(
                isUser = false,
                text = lastReply,
                matchedSkillName = matchedSkill?.fileName,
                brainTier = lastTier,
                answerSource = answerSource,
                openInBraveQuery = openInBraveQuery,
                traces = accumulatedTraces.toList(),
                showBrainSetupCard = showSetupCard
            )
        }
        if (autoSpeak && (answerSource != null || openInBraveQuery != null)) {
            speakText(lastReply)
        }
    }

    private suspend fun executeCalls(
        calls: List<ToolCallSpec>,
        startIndex: Int
    ): List<StepTrace> {
        if (calls.isEmpty()) return emptyList()
        val traces = mutableListOf<StepTrace>()

        calls.forEachIndexed { idx, call ->
            val stepNum = startIndex + idx + 1
            showOverlay("Step $stepNum: ${call.tool}")
            val result = runSingleTool(call)
            traces += StepTrace(
                stepIndex = stepNum,
                toolName = call.tool,
                detail = result.getOrElse { it.message ?: "Failed" },
                success = result.isSuccess
            )
            if (idx + 1 < calls.size) delay(500L)
        }
        return traces
    }

    private suspend fun runSingleTool(call: ToolCallSpec): Result<String> {
        val args = call.args
        val accessibility = AgyAccessibilityService.instance

        return when (call.tool) {
            "list_installed_apps" -> intentExecutor.listInstalledApps(args.optString("filter"))
            "launch_app" -> intentExecutor.launchApp(args.optString("app"))
            "call_contact" -> intentExecutor.callContactOrNumber(args.optString("target"))
            "uninstall_app" -> intentExecutor.uninstallApp(args.optString("app"))
            "open_app_info" -> intentExecutor.openAppInfo(args.optString("app"))
            "run_termux" -> intentExecutor.runTermuxCommand(args.optString("command"))
            "read_device_state" -> intentExecutor.readDeviceState()
            "list_files" -> intentExecutor.listFiles(args.optString("path"))
            "delete_file" -> intentExecutor.deleteFile(args.optString("path"))
            "open_url" -> intentExecutor.openUrl(
                url = args.optString("url"),
                preferBrave = args.optBoolean("prefer_brave", true)
            )
            "share_text" -> intentExecutor.shareText(
                text = args.optString("text"),
                subject = args.optString("subject", "Shared via AgyDroid")
            )
            "set_timer" -> intentExecutor.setTimer(
                seconds = args.optInt("seconds", 60),
                label = args.optString("label", "AgyDroid Timer")
            )
            "set_alarm" -> intentExecutor.setAlarm(
                hour = args.optInt("hour", 7),
                minute = args.optInt("minute", 0),
                label = args.optString("label", "AgyDroid Alarm")
            )
            "open_settings" -> intentExecutor.openSettings(args.optString("panel", "main"))
            "ui_inspect" -> {
                if (accessibility == null) Result.failure(IllegalStateException("Accessibility Service not enabled"))
                else Result.success(accessibility.dumpUiTreeSummary())
            }
            "ui_click" -> {
                if (accessibility == null) Result.failure(IllegalStateException("Accessibility Service not enabled"))
                else accessibility.clickByQuery(args.optString("query"))
            }
            "ui_long_click" -> {
                if (accessibility == null) Result.failure(IllegalStateException("Accessibility Service not enabled"))
                else accessibility.longClickByQuery(args.optString("query"))
            }
            "ui_input" -> {
                if (accessibility == null) Result.failure(IllegalStateException("Accessibility Service not enabled"))
                else accessibility.inputTextByQuery(args.optString("query"), args.optString("text"))
            }
            "ui_scroll" -> {
                if (accessibility == null) Result.failure(IllegalStateException("Accessibility Service not enabled"))
                else accessibility.scroll(args.optString("direction", "down").equals("down", true))
            }
            "ui_swipe" -> {
                if (accessibility == null) Result.failure(IllegalStateException("Accessibility Service not enabled"))
                else accessibility.swipe(
                    startX = args.optDouble("startX", 540.0).toFloat(),
                    startY = args.optDouble("startY", 1500.0).toFloat(),
                    endX = args.optDouble("endX", 540.0).toFloat(),
                    endY = args.optDouble("endY", 500.0).toFloat(),
                    durationMs = args.optLong("durationMs", 350L)
                )
            }
            "ui_global" -> {
                if (accessibility == null) Result.failure(IllegalStateException("Accessibility Service not enabled"))
                else accessibility.performGlobal(args.optString("action", "back"))
            }
            "wait_ms" -> {
                val ms = args.optLong("ms", 500L).coerceIn(100L, 10_000L)
                delay(ms)
                Result.success("Waited ${ms}ms")
            }
            else -> Result.failure(IllegalArgumentException("Unknown tool: ${call.tool}"))
        }
    }

    private fun showOverlay(status: String) {
        if (!Settings.canDrawOverlays(context)) return
        val intent = Intent(context, FloatingOverlayService::class.java).apply {
            action = FloatingOverlayService.ACTION_SHOW_STATUS
            putExtra(FloatingOverlayService.EXTRA_STATUS_TEXT, status)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    private fun hideOverlay() {
        val intent = Intent(context, FloatingOverlayService::class.java).apply {
            action = FloatingOverlayService.ACTION_HIDE
        }
        context.startService(intent)
    }

    companion object {
        private const val MAX_REACT_TURNS = 8
    }
}
