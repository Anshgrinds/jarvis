package com.agydroid.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.agydroid.app.agent.AgentOrchestrator
import com.agydroid.app.automation.AgyAccessibilityService
import com.agydroid.app.data.model.LlmProvider
import com.agydroid.app.data.model.WakeWordEngineType
import com.agydroid.app.data.storage.MarkdownSkillStore
import com.agydroid.app.data.storage.SecureConfigStore
import com.agydroid.app.ui.theme.AmberPrimary
import com.agydroid.app.ui.theme.CrimsonStop
import com.agydroid.app.ui.theme.EmeraldOk
import com.agydroid.app.ui.theme.OledOutline
import com.agydroid.app.ui.theme.OledSurface
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsHealthScreen(
    configStore: SecureConfigStore,
    skillStore: MarkdownSkillStore,
    orchestrator: AgentOrchestrator
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val config by configStore.config.collectAsState()
    val accessibilityConnected by AgyAccessibilityService.isConnected.collectAsState()

    var provider by remember(config) { mutableStateOf(config.provider) }
    var apiKey by remember(config) { mutableStateOf(config.apiKey) }
    var baseUrl by remember(config) { mutableStateOf(config.baseUrl) }
    var modelName by remember(config) { mutableStateOf(config.modelName) }
    var offlineModelPath by remember(config) { mutableStateOf(config.offlineModelPath) }
    var savedBanner by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var isTesting by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    var refreshTick by remember { mutableIntStateOf(0) }
    val overlayGranted = remember(refreshTick) { Settings.canDrawOverlays(context) }
    val allFilesGranted = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }
    val batteryIgnored = remember(refreshTick) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }
    val notificationsGranted = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val contactsGranted = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val callPhoneGranted = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTick++ }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Setup & Health", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "Encrypted API credentials & system automation permissions",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = OledSurface),
                border = BorderStroke(1.dp, OledOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Permissions & Battery Health", style = MaterialTheme.typography.titleLarge)

                    HealthRow(
                        title = "Accessibility UI Pilot",
                        subtitle = "Inspect screens & perform clicks/scrolls/inputs",
                        healthy = accessibilityConnected,
                        onGrant = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    )
                    HealthRow(
                        title = "Floating Overlay Pill",
                        subtitle = "Displays live step progress & emergency Stop button",
                        healthy = overlayGranted,
                        onGrant = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    )
                    HealthRow(
                        title = "Notifications",
                        subtitle = "Foreground service status for active automations",
                        healthy = notificationsGranted,
                        onGrant = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    )
                    HealthRow(
                        title = "All Files Access",
                        subtitle = "Allows agent to list & manage files in shared storage",
                        healthy = allFilesGranted,
                        onGrant = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    )
                    HealthRow(
                        title = "Contacts Access",
                        subtitle = "Allows \"Call <Name>\" voice & text commands",
                        healthy = contactsGranted,
                        onGrant = { notifLauncher.launch(Manifest.permission.READ_CONTACTS) }
                    )
                    HealthRow(
                        title = "Direct Phone Calls",
                        subtitle = "Places calls directly (otherwise opens dialer)",
                        healthy = callPhoneGranted,
                        onGrant = { notifLauncher.launch(Manifest.permission.CALL_PHONE) }
                    )
                    HealthRow(
                        title = "Unrestricted Battery (Infinix XOS / OEM)",
                        subtitle = "Prevents XOS background killer from stopping AgyDroid",
                        healthy = batteryIgnored,
                        onGrant = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = OledSurface),
                border = BorderStroke(1.dp, OledOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("3-Tier Hybrid Brain Settings", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "Tier 1 (Offline Engine) is always active. Configure Tier 2 (Offline .task/.litertlm) or Tier 3 (Cloud LLM) below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LlmProvider.entries.forEach { p ->
                            FilterChip(
                                selected = provider == p,
                                onClick = {
                                    provider = p
                                    baseUrl = p.defaultBaseUrl
                                    modelName = p.defaultModel
                                    savedBanner = false
                                    testStatus = null
                                },
                                label = { Text(p.displayName) }
                            )
                        }
                    }

                    if (provider == LlmProvider.OFFLINE_LOCAL) {
                        val detectedModels = remember(refreshTick) { skillStore.listOfflineModels() }
                        Text(
                            text = "Drop .task / .litertlm models (e.g. Gemma 4 E2B or Qwen 2.5/3.5 3B) into:\n${skillStore.modelsDir().absolutePath}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        if (detectedModels.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                detectedModels.forEach { file ->
                                    FilterChip(
                                        selected = offlineModelPath == file.absolutePath,
                                        onClick = { offlineModelPath = file.absolutePath },
                                        label = { Text(file.name) }
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = offlineModelPath,
                            onValueChange = { offlineModelPath = it; savedBanner = false },
                            label = { Text("Offline Model Path (.task / .litertlm)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it; savedBanner = false },
                            label = { Text("API Key (EncryptedSharedPreferences)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it; savedBanner = false },
                            label = { Text("Endpoint Base URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = modelName,
                            onValueChange = { modelName = it; savedBanner = false },
                            label = { Text("Model Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (provider == LlmProvider.GEMINI) {
                            val geminiModels = listOf(
                                "gemini-3.5-flash-lite",
                                "gemini-3.5-flash",
                                "gemini-2.5-flash",
                                "gemini-2.5-flash-lite"
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                geminiModels.forEach { m ->
                                    FilterChip(
                                        selected = modelName == m,
                                        onClick = { modelName = m; savedBanner = false },
                                        label = { Text(m) }
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                configStore.updateConfig(
                                    config.copy(
                                        provider = provider,
                                        apiKey = apiKey,
                                        baseUrl = baseUrl,
                                        modelName = modelName,
                                        offlineModelPath = offlineModelPath
                                    )
                                )
                                savedBanner = true
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (savedBanner) "Saved" else "Save")
                        }
                        OutlinedButton(
                            onClick = {
                                configStore.updateConfig(
                                    config.copy(
                                        provider = provider,
                                        apiKey = apiKey,
                                        baseUrl = baseUrl,
                                        modelName = modelName,
                                        offlineModelPath = offlineModelPath
                                    )
                                )
                                isTesting = true
                                testStatus = "Testing..."
                                coroutineScope.launch {
                                    val res = orchestrator.testBrainConnection()
                                    testStatus = res.getOrElse { "Failed: ${it.message}" }
                                    isTesting = false
                                }
                            },
                            enabled = !isTesting,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isTesting) "Testing..." else "Test Connection")
                        }
                    }

                    if (testStatus != null) {
                        Text(
                            text = testStatus!!,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (testStatus!!.startsWith("Failed")) CrimsonStop else EmeraldOk
                        )
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = OledSurface),
                border = BorderStroke(1.dp, OledOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Wake-Word Engine (\"Jarvis\")", style = MaterialTheme.typography.titleLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WakeWordEngineType.entries.forEach { engine ->
                            FilterChip(
                                selected = config.wakeWordEngine == engine,
                                onClick = {
                                    configStore.updateConfig(config.copy(wakeWordEngine = engine))
                                },
                                label = { Text(engine.displayName) }
                            )
                        }
                    }

                    Text(
                        text = "Detection Threshold: ${"%.2f".format(config.wakeWordSensitivity)} (lower = more sensitive)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Slider(
                        value = config.wakeWordSensitivity.coerceIn(0.35f, 0.85f),
                        onValueChange = { valPct ->
                            configStore.updateConfig(config.copy(wakeWordSensitivity = valPct))
                            com.agydroid.app.wakeword.JarvisWakeWordService.updateThreshold(context, valPct)
                        },
                        valueRange = 0.35f..0.85f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Start on Boot", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Restart Always-Listening after phone reboot",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = config.autoStartOnBoot,
                            onCheckedChange = { checked ->
                                configStore.updateConfig(config.copy(autoStartOnBoot = checked))
                            }
                        )
                    }
                }
            }
        }

        item {
            val skills by skillStore.skills.collectAsState()
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = OledSurface),
                border = BorderStroke(1.dp, OledOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Lock-Screen Privacy", style = MaterialTheme.typography.titleLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Require unlock for personal data & shell commands",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Allows Q&A, alarms, timers, and DND while locked; prompts unlock for calls, apps, files & Termux.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = config.lockScreenPrivacyEnabled,
                            onCheckedChange = { checked ->
                                configStore.updateConfig(config.copy(lockScreenPrivacyEnabled = checked))
                            }
                        )
                    }

                    Text(
                        text = "Skill Access Preview (via YAML requires_unlock):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    skills.filter { !it.isGlobalRules }.forEach { skill ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${skill.title} (${skill.fileName})",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (skill.requiresUnlock) {
                                    AmberPrimary.copy(alpha = 0.16f)
                                } else {
                                    EmeraldOk.copy(alpha = 0.16f)
                                }
                            ) {
                                Text(
                                    text = if (skill.requiresUnlock) "LOCKED" else "PUBLIC",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (skill.requiresUnlock) AmberPrimary else EmeraldOk,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthRow(
    title: String,
    subtitle: String,
    healthy: Boolean,
    onGrant: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (healthy) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = EmeraldOk.copy(alpha = 0.16f)
            ) {
                Text(
                    text = "READY",
                    style = MaterialTheme.typography.labelMedium,
                    color = EmeraldOk,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        } else {
            OutlinedButton(onClick = onGrant) {
                Text("Enable", color = CrimsonStop)
            }
        }
    }
}
