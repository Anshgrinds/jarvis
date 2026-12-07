package com.agydroid.app.ui.screens

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.agydroid.app.AgyDroidApplication
import com.agydroid.app.agent.PrivacyGuard
import com.agydroid.app.agent.PrivacyTier
import com.agydroid.app.ui.theme.AgyBlue
import com.agydroid.app.ui.theme.AgyCyan
import com.agydroid.app.ui.theme.AgyDroidTheme
import com.agydroid.app.ui.theme.AmberPrimary
import com.agydroid.app.ui.theme.OledCanvas
import com.agydroid.app.wakeword.JarvisWakeWordService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

class JarvisAssistActivity : ComponentActivity(), TextToSpeech.OnInitListener {

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var statusTitle by mutableStateOf("Listening...")
    private var transcriptText by mutableStateOf("Speak your command")
    private var isListeningState by mutableStateOf(true)
    private var isLockedPrivacyBadge by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

            JarvisWakeWordService.pauseDetection(this)
            playActivationChime()
            tts = TextToSpeech(this, this)

            setContent {
                AgyDroidTheme {
                    JarvisOrbOverlay(
                        statusTitle = statusTitle,
                        transcript = transcriptText,
                        isListening = isListeningState,
                        isPrivacyLocked = isLockedPrivacyBadge,
                        onRetryListen = { startVoiceCapture() },
                        onDismiss = { finish() }
                    )
                }
            }

            startVoiceCapture()
        } catch (e: Exception) {
            val traceSummary = e.stackTraceToString().lineSequence().take(2).joinToString(" | ")
            JarvisWakeWordService.recordDiagnostic("AssistActivity Crash: $traceSummary")
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        JarvisWakeWordService.isTriggering.set(false)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(JarvisWakeWordService.WAKE_ALERT_NOTIF_ID)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.getDefault()
            ttsReady = true
        }
    }

    private fun playActivationChime() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 180)
        }
    }

    private fun startVoiceCapture() {
        isListeningState = true
        statusTitle = "Jarvis is listening..."
        transcriptText = "Speak your command"

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusTitle = "Speech recognition unavailable"
            isListeningState = false
            return
        }

        speechRecognizer?.destroy()
        val sr = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = sr

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                isListeningState = false
                statusTitle = "Processing..."
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onError(error: Int) {
                isListeningState = false
                statusTitle = "Didn't catch that"
                transcriptText = "Tap Listen Again or Dismiss"
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    val container = (application as AgyDroidApplication).container
                    val locked = container.configStore.config.value.lockScreenPrivacyEnabled &&
                        PrivacyGuard.isDeviceLocked(this@JarvisAssistActivity)
                    val matchedSkill = container.skillStore.matchSkillForQuery(partial)
                    val assessment = PrivacyGuard.assessCommand(partial, matchedSkill)
                    transcriptText = if (locked && (assessment.hideScreenPreview || assessment.tier == PrivacyTier.PRIVATE)) {
                        "Private command captured..."
                    } else {
                        partial
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                isListeningState = false
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (spoken.isNullOrBlank()) {
                    statusTitle = "No speech detected"
                    return
                }
                executeCommandAndSpeak(spoken)
            }
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
        }
        runCatching { sr.startListening(intent) }
    }

    private fun executeCommandAndSpeak(command: String) {
        val container = (application as AgyDroidApplication).container
        val cfg = container.configStore.config.value
        val matchedSkill = container.skillStore.matchSkillForQuery(command)
        val assessment = PrivacyGuard.assessCommand(command, matchedSkill)

        if (cfg.lockScreenPrivacyEnabled &&
            PrivacyGuard.isDeviceLocked(this) &&
            assessment.tier == PrivacyTier.PRIVATE
        ) {
            isLockedPrivacyBadge = true
            statusTitle = "Authentication required to continue"
            transcriptText = "Unlock your phone to run this private action."
            speakWithoutFinish("For your privacy, please unlock your phone first.")

            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    runOnUiThread {
                        isLockedPrivacyBadge = false
                        transcriptText = command
                        runAuthorizedCommand(command)
                    }
                }

                override fun onDismissCancelled() {
                    runOnUiThread {
                        isLockedPrivacyBadge = false
                        statusTitle = "Unlock Cancelled"
                        transcriptText = "Private command discarded."
                        lifecycleScope.launch {
                            delay(1200L)
                            finish()
                        }
                    }
                }

                override fun onDismissError() {
                    runOnUiThread {
                        isLockedPrivacyBadge = false
                        statusTitle = "Authentication Failed"
                        transcriptText = "Private command discarded."
                        lifecycleScope.launch {
                            delay(1200L)
                            finish()
                        }
                    }
                }
            })
            return
        }

        transcriptText = if (assessment.hideScreenPreview && PrivacyGuard.isDeviceLocked(this)) {
            "Executing command..."
        } else {
            command
        }
        runAuthorizedCommand(command)
    }

    private fun runAuthorizedCommand(command: String) {
        statusTitle = "Executing..."
        val container = (application as AgyDroidApplication).container

        val beforeCount = container.orchestrator.messages.value.size
        container.orchestrator.submitCommand(command, autoSpeakInApp = false)

        lifecycleScope.launch {
            var waited = 0
            while (container.orchestrator.isBusy.value && waited < 15_000) {
                delay(200L)
                waited += 200
            }
            val messages = container.orchestrator.messages.value
            val reply = if (messages.size > beforeCount) {
                messages.lastOrNull { !it.isUser }?.text ?: "Done."
            } else {
                "Executed command."
            }
            statusTitle = "Jarvis"
            transcriptText = reply
            speakAndFinish(reply)
        }
    }

    private fun speakWithoutFinish(text: String) {
        if (!ttsReady || tts == null) return
        tts?.setOnUtteranceProgressListener(null)
        tts?.speak(text.take(280), TextToSpeech.QUEUE_FLUSH, null, "jarvis_privacy_prompt")
    }

    private fun speakAndFinish(text: String) {
        if (!ttsReady || tts == null) {
            lifecycleScope.launch {
                delay(2000L)
                finish()
            }
            return
        }

        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                runOnUiThread { finish() }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                runOnUiThread { finish() }
            }
        })
        tts?.speak(text.take(280), TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
    }

    override fun onDestroy() {
        runCatching { speechRecognizer?.destroy() }
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        JarvisWakeWordService.resumeDetection(this)
        super.onDestroy()
    }
}

@Composable
private fun JarvisOrbOverlay(
    statusTitle: String,
    transcript: String,
    isListening: Boolean,
    isPrivacyLocked: Boolean,
    onRetryListen: () -> Unit,
    onDismiss: () -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "jarvisOrb")
    val pulse by infinite.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening) 850 else 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbPulse"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OledCanvas.copy(alpha = 0.96f))
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(210.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = (size.minDimension / 2f) * pulse
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            AgyCyan.copy(alpha = 0.9f),
                            AgyBlue.copy(alpha = 0.5f),
                            Color(0xFF6366F1).copy(alpha = 0.18f),
                            Color.Transparent
                        )
                    ),
                    radius = radius
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.25f),
                    radius = radius * 0.36f
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        if (isPrivacyLocked) {
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                color = AmberPrimary.copy(alpha = 0.16f)
            ) {
                Text(
                    text = "LOCK-SCREEN PRIVACY GUARD",
                    style = MaterialTheme.typography.labelMedium,
                    color = AmberPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        Text(
            text = statusTitle,
            style = MaterialTheme.typography.headlineMedium,
            color = if (isPrivacyLocked) AmberPrimary else MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = transcript,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(32.dp))

        if (!isListening) {
            Button(
                onClick = onRetryListen,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Listen Again")
            }
            Spacer(Modifier.height(10.dp))
        }
        OutlinedButton(onClick = onDismiss) {
            Text("Dismiss")
        }
    }
}
