package com.agydroid.app.ui.screens

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.agydroid.app.agent.AgentOrchestrator
import com.agydroid.app.data.model.AgentMessage
import com.agydroid.app.data.model.ExecutionMode
import com.agydroid.app.data.storage.SecureConfigStore
import com.agydroid.app.ui.theme.CrimsonStop
import com.agydroid.app.ui.theme.EmeraldOk
import com.agydroid.app.ui.theme.OledOutline
import com.agydroid.app.ui.theme.OledSurface
import com.agydroid.app.ui.theme.OledSurfaceHigh
import com.agydroid.app.wakeword.JarvisWakeWordService
import com.agydroid.app.wakeword.WakeWordTelemetry
import kotlinx.coroutines.delay

@Composable
fun AgentScreen(
    orchestrator: AgentOrchestrator,
    configStore: SecureConfigStore,
    onOpenBrainSetup: () -> Unit = {}
) {
    val messages by orchestrator.messages.collectAsState()
    val isBusy by orchestrator.isBusy.collectAsState()
    val config by configStore.config.collectAsState()
    val isWakeListening by JarvisWakeWordService.isListening.collectAsState()
    val wakeTelemetry by JarvisWakeWordService.telemetry.collectAsState()
    val lastTriggeredAtMs by JarvisWakeWordService.lastTriggeredAtMs.collectAsState()
    val lastTriggerStatus by JarvisWakeWordService.lastTriggerStatus.collectAsState()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var input by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }

    val micGranted = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val overlayGranted = remember(refreshTick) { Settings.canDrawOverlays(context) }
    val fullScreenGranted = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.canUseFullScreenIntent()
        } else {
            true
        }
    }
    val batteryIgnored = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshTick++
        if (granted) {
            configStore.updateConfig(config.copy(wakeWordEnabled = true))
            JarvisWakeWordService.start(context)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                input = spoken
                orchestrator.submitCommand(spoken)
                input = ""
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header + Execution Mode Selector
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Jarvis", style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = "${config.provider.displayName} • ${config.modelName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExecutionMode.entries.forEach { mode ->
                    FilterChip(
                        selected = config.executionMode == mode,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            configStore.setExecutionMode(mode)
                        },
                        label = { Text(mode.displayName) }
                    )
                }
            }
        }

        if (isBusy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // Always-Listening Setup, Live Monitor & XOS Survival Card
        AlwaysListeningChecklistCard(
            isListening = isWakeListening,
            telemetry = wakeTelemetry,
            threshold = config.wakeWordSensitivity,
            lastTriggeredAtMs = lastTriggeredAtMs,
            lastTriggerStatus = lastTriggerStatus,
            micGranted = micGranted,
            overlayGranted = overlayGranted,
            fullScreenGranted = fullScreenGranted,
            batteryIgnored = batteryIgnored,
            onTestTrigger = { JarvisWakeWordService.testTriggerNow(context) },
            onThresholdChange = { nextThreshold ->
                configStore.updateConfig(config.copy(wakeWordSensitivity = nextThreshold))
                JarvisWakeWordService.updateThreshold(context, nextThreshold)
            },
            onToggleListening = { enable ->
                if (enable) {
                    if (!micGranted) {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        configStore.updateConfig(config.copy(wakeWordEnabled = true))
                        JarvisWakeWordService.start(context)
                    }
                } else {
                    configStore.updateConfig(config.copy(wakeWordEnabled = false))
                    JarvisWakeWordService.stop(context)
                }
            },
            onGrantMic = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
            onGrantOverlay = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            },
            onGrantFullScreen = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                            Uri.parse("package:${context.packageName}")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            },
            onGrantBattery = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                AgentMessageBubble(
                    message = msg,
                    onApprove = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        orchestrator.approvePendingCalls(msg.id)
                    },
                    onOpenBrainSetup = onOpenBrainSetup,
                    onOpenInBrave = { q -> orchestrator.openQueryInBrave(q) },
                    onSpeak = { text -> orchestrator.speakText(text) }
                )
            }
        }

        // Quick-action chips
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val presets = listOf(
                "Run Study Mode",
                "Launch Brave and search Kotlin",
                "Open Wi-Fi settings",
                "Inspect screen"
            )
            items(presets) { preset ->
                SuggestionChip(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        orchestrator.submitCommand(preset)
                    },
                    label = { Text(preset) }
                )
            }
        }

        // Command input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Command Jarvis...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (input.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            orchestrator.submitCommand(input)
                            input = ""
                        }
                    }
                ),
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp)
            )

            IconButton(
                onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(
                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                        )
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Dictate AgyDroid task")
                    }
                    runCatching { speechLauncher.launch(intent) }
                }
            ) {
                Icon(Icons.Rounded.Mic, contentDescription = "Dictate")
            }

            if (isBusy) {
                IconButton(onClick = { orchestrator.cancelRunningAutomation() }) {
                    Icon(Icons.Rounded.Stop, contentDescription = "Stop", tint = CrimsonStop)
                }
            } else {
                IconButton(
                    onClick = {
                        if (input.isNotBlank()) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            orchestrator.submitCommand(input)
                            input = ""
                        }
                    }
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun AlwaysListeningChecklistCard(
    isListening: Boolean,
    telemetry: WakeWordTelemetry,
    threshold: Float,
    lastTriggeredAtMs: Long,
    lastTriggerStatus: String,
    micGranted: Boolean,
    overlayGranted: Boolean,
    fullScreenGranted: Boolean,
    batteryIgnored: Boolean,
    onTestTrigger: () -> Unit,
    onThresholdChange: (Float) -> Unit,
    onToggleListening: (Boolean) -> Unit,
    onGrantMic: () -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantFullScreen: () -> Unit,
    onGrantBattery: () -> Unit
) {
    val allReady = micGranted && overlayGranted && fullScreenGranted && batteryIgnored
    var expanded by remember(allReady) { mutableStateOf(!allReady) }
    var flashTriggered by remember { mutableStateOf(false) }

    LaunchedEffect(lastTriggeredAtMs) {
        if (lastTriggeredAtMs > 0L) {
            flashTriggered = true
            delay(1800L)
            flashTriggered = false
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = OledSurface),
        border = BorderStroke(
            width = if (flashTriggered) 2.dp else 1.dp,
            color = when {
                flashTriggered -> EmeraldOk
                isListening -> EmeraldOk.copy(alpha = 0.55f)
                else -> OledOutline
            }
        )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            flashTriggered -> "HEY JARVIS TRIGGERED!"
                            isListening -> "Always-Listening: ON (\"Hey Jarvis\")"
                            else -> "Always-Listening Setup"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isListening || flashTriggered) EmeraldOk else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isListening) {
                            telemetry.engineStatus
                        } else if (allReady) {
                            "XOS guard checks healthy"
                        } else {
                            "Tap to complete XOS wake-word checks"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = isListening, onCheckedChange = onToggleListening)
            }

            if (isListening) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "RMS Audio Level: ${telemetry.rmsLevel} (${"%.1f".format(telemetry.dbLevel)} dB)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Peak Wake Score: ${"%.2f".format(telemetry.peakScore)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (telemetry.peakScore >= threshold) EmeraldOk else MaterialTheme.colorScheme.secondary
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { telemetry.detectionScore.coerceIn(0f, 1f) },
                    color = if (flashTriggered || telemetry.detectionScore >= threshold) {
                        EmeraldOk
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Score: ${"%.2f".format(telemetry.detectionScore)} • Threshold: ${"%.2f".format(threshold)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = if (telemetry.onnxActive) "ONNX" else "VAD",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Slider(
                    value = threshold.coerceIn(0.35f, 0.85f),
                    onValueChange = onThresholdChange,
                    valueRange = 0.35f..0.85f
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lastTriggerStatus,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    OutlinedButton(onClick = onTestTrigger) {
                        Text("Test Trigger Now")
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ChecklistItem("Microphone (RECORD_AUDIO)", micGranted, onGrantMic)
                    ChecklistItem("canDrawOverlays: $overlayGranted", overlayGranted, onGrantOverlay)
                    ChecklistItem("canUseFullScreenIntent: $fullScreenGranted", fullScreenGranted, onGrantFullScreen)
                    ChecklistItem("isIgnoringBatteryOptimizations: $batteryIgnored", batteryIgnored, onGrantBattery)
                    Text(
                        text = "lastLaunchAttempt: $lastTriggerStatus",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Tip: Open Recent Apps on Infinix XOS and tap the Lock icon on Jarvis so it isn't killed.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }
    }
}

@Composable
private fun ChecklistItem(label: String, ok: Boolean, onFix: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (ok) "✓ $label" else "• $label",
            style = MaterialTheme.typography.bodyMedium,
            color = if (ok) EmeraldOk else MaterialTheme.colorScheme.onSurface
        )
        if (!ok) {
            OutlinedButton(onClick = onFix) { Text("Fix") }
        }
    }
}

@Composable
private fun AgentMessageBubble(
    message: AgentMessage,
    onApprove: () -> Unit,
    onOpenBrainSetup: () -> Unit,
    onOpenInBrave: (String) -> Unit,
    onSpeak: (String) -> Unit
) {
    var traceExpanded by remember { mutableStateOf(false) }
    val isAnswerCard = message.answerSource != null

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (message.isUser) OledSurfaceHigh else OledSurface
        ),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isAnswerCard -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
                message.isUser -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                else -> OledOutline
            }
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (message.isUser) "YOU" else (message.brainTier?.badge ?: "JARVIS"),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (message.isUser) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                )
                if (message.matchedSkillName != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "SKILL: ${message.matchedSkillName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            if (isAnswerCard) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "JARVIS ANSWER • ${message.answerSource}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            Text(text = message.text, style = MaterialTheme.typography.bodyMedium)

            if (!message.isUser && (isAnswerCard || message.openInBraveQuery != null)) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onSpeak(message.text) }) {
                        Text("Speak")
                    }
                    if (message.openInBraveQuery != null) {
                        OutlinedButton(onClick = { onOpenInBrave(message.openInBraveQuery) }) {
                            Text("Open in Brave")
                        }
                    }
                }
            }

            if (message.showBrainSetupCard) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onOpenBrainSetup,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Add Free API Key / Load Offline Model")
                }
            }

            if (message.pendingApprovalCalls.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                message.pendingApprovalCalls.forEach { call ->
                    Text(
                        text = "• ${call.summary()}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onApprove,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Approve & Execute")
                }
            }

            if (message.traces.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { traceExpanded = !traceExpanded }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Execution Trace (${message.traces.size} steps)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = if (traceExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null
                    )
                }

                AnimatedVisibility(visible = traceExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        message.traces.forEach { step ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (step.success) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                    contentDescription = null,
                                    tint = if (step.success) EmeraldOk else CrimsonStop
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "#${step.stepIndex} ${step.toolName}: ${step.detail}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
