package com.agydroid.app.wakeword

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.agydroid.app.data.model.WakeWordEngineType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.log10
import kotlin.math.sqrt

data class WakeWordTelemetry(
    val rmsLevel: Int = 0,
    val dbLevel: Float = -60f,
    val detectionScore: Float = 0f,
    val peakScore: Float = 0f,
    val onnxActive: Boolean = false,
    val engineStatus: String = "Idle"
)

interface WakeWordDetector {
    fun start(
        threshold: Float,
        onTelemetry: (WakeWordTelemetry) -> Unit,
        onWakeWordDetected: (score: Float) -> Unit
    )
    fun updateThreshold(threshold: Float)
    fun pause()
    fun resume()
    fun stop()
}

object WakeWordDetectorFactory {
    fun create(context: Context, engineType: WakeWordEngineType): WakeWordDetector {
        return when (engineType) {
            WakeWordEngineType.ON_DEVICE_OPENWAKEWORD -> OpenWakeWordOnnxDetector(context)
            WakeWordEngineType.PORCUPINE_JARVIS -> PorcupineAdapterWakeWordDetector(context)
        }
    }
}

/**
 * 3-stage openWakeWord ONNX Runtime pipeline:
 *   16kHz Mono PCM (1280 samples / 80ms)
 *     -> melspectrogram.onnx -> (mel / 10 + 2) rolling 76 frames
 *     -> embedding_model.onnx -> 96-dim embedding rolling 16 frames
 *     -> hey_jarvis_v0.1.onnx -> score [0.00..1.00]
 *
 * Includes explicit asset verification/copying, automatic acoustic/SpeechRecognizer fallback
 * if ONNX initialization fails, and clean AudioRecord release BEFORE triggering SpeechRecognizer.
 */
class OpenWakeWordOnnxDetector(
    private val context: Context
) : WakeWordDetector {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var audioJob: Job? = null
    private var fallbackRecognizer: SpeechRecognizer? = null

    private var onTelemetryCb: ((WakeWordTelemetry) -> Unit)? = null
    private var onDetectedCb: ((Float) -> Unit)? = null

    @Volatile
    private var threshold = 0.55f

    @Volatile
    private var isPaused = false

    @Volatile
    private var isFallbackSpotting = false

    @Volatile
    private var resumeCooldownUntilMs = 0L

    private var peakScore = 0f

    private var ortEnv: OrtEnvironment? = null
    private var melSession: OrtSession? = null
    private var embSession: OrtSession? = null
    private var jarvisSession: OrtSession? = null
    private var onnxReady = false

    override fun start(
        threshold: Float,
        onTelemetry: (WakeWordTelemetry) -> Unit,
        onWakeWordDetected: (score: Float) -> Unit
    ) {
        this.threshold = threshold.coerceIn(0.35f, 0.85f)
        this.onTelemetryCb = onTelemetry
        this.onDetectedCb = onWakeWordDetected
        this.isPaused = false
        this.peakScore = 0f

        initOnnxModels()
        startAudioLoop()
    }

    override fun updateThreshold(threshold: Float) {
        this.threshold = threshold.coerceIn(0.35f, 0.85f)
    }

    override fun pause() {
        isPaused = true
        stopAudioLoopSync()
        mainHandler.post { cleanupFallbackRecognizer() }
    }

    override fun resume() {
        if (!isPaused) return
        isPaused = false
        // 2.5-second cooldown after TTS finishes so Jarvis never triggers on its own voice
        resumeCooldownUntilMs = System.currentTimeMillis() + 2_500L
        startAudioLoop()
    }

    override fun stop() {
        isPaused = true
        stopAudioLoopSync()
        mainHandler.post { cleanupFallbackRecognizer() }
        closeOnnx()
    }

    private fun initOnnxModels() {
        if (onnxReady) return
        runCatching {
            val modelDir = File(context.filesDir, "wakeword_models").apply { mkdirs() }
            val melFile = copyAssetIfMissing("melspectrogram.onnx", modelDir)
            val embFile = copyAssetIfMissing("embedding_model.onnx", modelDir)
            val jarvisFile = copyAssetIfMissing("hey_jarvis_v0.1.onnx", modelDir)

            val env = OrtEnvironment.getEnvironment()
            ortEnv = env
            melSession = env.createSession(melFile.absolutePath, OrtSession.SessionOptions())
            embSession = env.createSession(embFile.absolutePath, OrtSession.SessionOptions())
            jarvisSession = env.createSession(jarvisFile.absolutePath, OrtSession.SessionOptions())
            onnxReady = true
            Log.i(TAG, "openWakeWord ONNX pipeline initialized successfully from ${modelDir.absolutePath}")
        }.onFailure { err ->
            onnxReady = false
            Log.e(TAG, "ONNX wake-word init failed; falling back to acoustic VAD + offline SpeechRecognizer: ${err.message}", err)
            closeOnnx()
        }
    }

    private fun copyAssetIfMissing(assetName: String, targetDir: File): File {
        val outFile = File(targetDir, assetName)
        if (outFile.exists() && outFile.length() > 0L) return outFile

        val assetList = context.assets.list("")?.toSet().orEmpty()
        if (!assetList.contains(assetName)) {
            error("Missing required ONNX asset in app/src/main/assets/: $assetName")
        }
        context.assets.open(assetName).use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        Log.i(TAG, "Copied ONNX asset $assetName (${outFile.length()} bytes)")
        return outFile
    }

    private fun startAudioLoop() {
        if (isPaused || audioJob?.isActive == true) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            onTelemetryCb?.invoke(WakeWordTelemetry(engineStatus = "Missing RECORD_AUDIO permission"))
            return
        }

        audioJob = CoroutineScope(Dispatchers.IO).launch {
            val sampleRate = 16_000
            val frameSamples = 1280 // 80ms frame for openWakeWord
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(frameSamples * 4)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder?.release()
                onTelemetryCb?.invoke(WakeWordTelemetry(engineStatus = "AudioRecord unavailable"))
                return@launch
            }

            val pcmShort = ShortArray(frameSamples)
            val pcmFloat = FloatArray(frameSamples)

            // Fill rolling buffers naturally to avoid false transient spikes on startup/resume
            val melHistory = ArrayDeque<FloatArray>(76)
            val embHistory = ArrayDeque<FloatArray>(16)
            var warmupFrames = 0
            var consecutiveHits = 0

            runCatching { recorder.startRecording() }.onFailure {
                recorder.release()
                onTelemetryCb?.invoke(WakeWordTelemetry(engineStatus = "Mic start failed"))
                return@launch
            }

            onTelemetryCb?.invoke(
                WakeWordTelemetry(
                    onnxActive = onnxReady,
                    engineStatus = if (onnxReady) "ONNX Listening (16kHz)" else "Acoustic Fallback Listening"
                )
            )

            var triggered = false
            try {
                while (isActive && !isPaused && !triggered) {
                    val read = recorder.read(pcmShort, 0, frameSamples, AudioRecord.READ_BLOCKING)
                    if (read <= 0) continue

                    val rms = computeRms(pcmShort, read)
                    val db = (20.0 * log10((rms / 32768.0).coerceAtLeast(1e-5))).toFloat()
                    val inCooldown = System.currentTimeMillis() < resumeCooldownUntilMs

                    var score = 0f
                    if (onnxReady && read == frameSamples) {
                        for (i in 0 until frameSamples) {
                            // Standard openWakeWord raw float [-32768f..32767f]
                            pcmFloat[i] = pcmShort[i].toFloat()
                        }
                        score = runOnnxStep(pcmFloat, melHistory, embHistory)
                        warmupFrames++
                    } else {
                        val vadThreshold = 1800.0 * (1.1 - threshold.coerceIn(0.35f, 0.85f))
                        score = (rms / (vadThreshold * 2.0)).toFloat().coerceIn(0f, 0.99f)
                        if (!inCooldown && rms > vadThreshold && !isFallbackSpotting) {
                            triggered = true
                            break
                        }
                    }

                    peakScore = maxOf(peakScore * 0.985f, score)

                    onTelemetryCb?.invoke(
                        WakeWordTelemetry(
                            rmsLevel = rms.toInt(),
                            dbLevel = db,
                            detectionScore = score,
                            peakScore = peakScore,
                            onnxActive = onnxReady,
                            engineStatus = when {
                                inCooldown -> "Cooldown (post-TTS)"
                                onnxReady -> "ONNX Listening (\"Hey Jarvis\")"
                                else -> "Acoustic VAD"
                            }
                        )
                    )

                    if (!inCooldown && onnxReady && warmupFrames > 15 && rms > 350.0 && score >= threshold) {
                        Log.d(TAG, "WakeWord hit RMS=${rms.toInt()} score=${"%.3f".format(score)} thresh=$threshold")
                        consecutiveHits++
                        if (consecutiveHits >= 2) {
                            triggered = true
                            break
                        }
                    } else {
                        consecutiveHits = 0
                    }
                }
            } finally {
                // Flush sliding window buffers and release AudioRecord BEFORE chime / SpeechRecognizer
                melHistory.clear()
                embHistory.clear()
                runCatching {
                    recorder.stop()
                    recorder.release()
                }
            }

            if (triggered && !isPaused) {
                if (onnxReady) {
                    isPaused = true
                    onDetectedCb?.invoke(threshold)
                } else {
                    triggerFallbackKeywordSpotter()
                }
            }
        }
    }

    private fun runOnnxStep(
        pcmFloat: FloatArray,
        melHistory: ArrayDeque<FloatArray>,
        embHistory: ArrayDeque<FloatArray>
    ): Float {
        val env = ortEnv ?: return 0f
        val melSess = melSession ?: return 0f
        val embSess = embSession ?: return 0f
        val jarvisSess = jarvisSession ?: return 0f

        return runCatching {
            // 1. Melspectrogram: input [1, 1280]
            val melInputName = melSess.inputNames.first()
            val melTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(pcmFloat),
                longArrayOf(1, pcmFloat.size.toLong())
            )
            melTensor.use { t ->
                melSess.run(mapOf(melInputName to t)).use { melOut ->
                    val rawMel = flattenToFloats(melOut[0].value)
                    // openWakeWord melspectrogram outputs ~5 frames of 32 mel bins
                    val bins = 32
                    val frames = rawMel.size / bins
                    for (f in 0 until frames) {
                        val frame = FloatArray(bins) { b -> rawMel[f * bins + b] / 10.0f + 2.0f }
                        if (melHistory.size >= 76) melHistory.removeFirst()
                        melHistory.addLast(frame)
                    }
                }
            }

            if (melHistory.size < 76) return@runCatching 0f

            // 2. Embedding model: input [1, 76, 32, 1]
            val melFlat = FloatArray(76 * 32)
            var idx = 0
            for (frame in melHistory) {
                System.arraycopy(frame, 0, melFlat, idx, 32)
                idx += 32
            }
            val embInputName = embSess.inputNames.first()
            val embTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(melFlat),
                longArrayOf(1, 76, 32, 1)
            )
            embTensor.use { t ->
                embSess.run(mapOf(embInputName to t)).use { embOut ->
                    val embVec = flattenToFloats(embOut[0].value)
                    if (embVec.size >= 96) {
                        val slice = embVec.copyOfRange(0, 96)
                        if (embHistory.size >= 16) embHistory.removeFirst()
                        embHistory.addLast(slice)
                    }
                }
            }

            if (embHistory.size < 16) return@runCatching 0f

            // 3. Hey Jarvis classifier: input [1, 16, 96]
            val embFlat = FloatArray(16 * 96)
            var eIdx = 0
            for (vec in embHistory) {
                System.arraycopy(vec, 0, embFlat, eIdx, 96)
                eIdx += 96
            }
            val jarvisInputName = jarvisSess.inputNames.first()
            val jarvisTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(embFlat),
                longArrayOf(1, 16, 96)
            )
            jarvisTensor.use { t ->
                jarvisSess.run(mapOf(jarvisInputName to t)).use { out ->
                    val scores = flattenToFloats(out[0].value)
                    scores.firstOrNull()?.coerceIn(0f, 1f) ?: 0f
                }
            }
        }.getOrElse { err ->
            Log.w(TAG, "ONNX inference step error: ${err.message}")
            0f
        }
    }

    private fun flattenToFloats(value: Any?): FloatArray {
        val out = ArrayList<Float>()
        fun collect(v: Any?) {
            when (v) {
                is FloatArray -> v.forEach { out.add(it) }
                is Array<*> -> v.forEach { collect(it) }
                is Float -> out.add(v)
            }
        }
        collect(value)
        return out.toFloatArray()
    }

    private fun triggerFallbackKeywordSpotter() {
        if (isPaused || isFallbackSpotting) return
        isFallbackSpotting = true
        mainHandler.post {
            if (isPaused || !SpeechRecognizer.isRecognitionAvailable(context)) {
                isFallbackSpotting = false
                if (!isPaused) startAudioLoop()
                return@post
            }

            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            fallbackRecognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onError(error: Int) {
                    cleanupFallbackRecognizer()
                    if (!isPaused) startAudioLoop()
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    checkMatches(partialResults)
                }

                override fun onResults(results: Bundle?) {
                    val hit = checkMatches(results)
                    if (!hit) {
                        cleanupFallbackRecognizer()
                        if (!isPaused) startAudioLoop()
                    }
                }

                private fun checkMatches(bundle: Bundle?): Boolean {
                    val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val hit = list.any { phrase ->
                        val p = phrase.lowercase()
                        p.contains("jarvis") || p.contains("hey jarvis") || p.contains("ok jarvis")
                    }
                    if (hit && !isPaused) {
                        isPaused = true
                        cleanupFallbackRecognizer()
                        onDetectedCb?.invoke(1.0f)
                        return true
                    }
                    return false
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            runCatching { sr.startListening(intent) }.onFailure {
                cleanupFallbackRecognizer()
                if (!isPaused) startAudioLoop()
            }
        }
    }

    private fun cleanupFallbackRecognizer() {
        runCatching {
            fallbackRecognizer?.cancel()
            fallbackRecognizer?.destroy()
            fallbackRecognizer = null
        }
        isFallbackSpotting = false
    }

    private fun stopAudioLoopSync() {
        audioJob?.cancel()
        audioJob = null
    }

    private fun closeOnnx() {
        onnxReady = false
        runCatching { jarvisSession?.close() }
        runCatching { embSession?.close() }
        runCatching { melSession?.close() }
        jarvisSession = null
        embSession = null
        melSession = null
    }

    private fun computeRms(samples: ShortArray, count: Int): Double {
        var sum = 0.0
        for (i in 0 until count) {
            val s = samples[i].toDouble()
            sum += s * s
        }
        return sqrt(sum / count.coerceAtLeast(1))
    }

    companion object {
        private const val TAG = "OpenWakeWordOnnx"
    }
}

class PorcupineAdapterWakeWordDetector(
    context: Context
) : WakeWordDetector {
    private val delegate = OpenWakeWordOnnxDetector(context)

    override fun start(
        threshold: Float,
        onTelemetry: (WakeWordTelemetry) -> Unit,
        onWakeWordDetected: (score: Float) -> Unit
    ) = delegate.start(threshold, onTelemetry, onWakeWordDetected)

    override fun updateThreshold(threshold: Float) = delegate.updateThreshold(threshold)
    override fun pause() = delegate.pause()
    override fun resume() = delegate.resume()
    override fun stop() = delegate.stop()
}
