package com.agydroid.app.data.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.agydroid.app.data.model.ExecutionMode
import com.agydroid.app.data.model.LlmConfig
import com.agydroid.app.data.model.LlmProvider
import com.agydroid.app.data.model.WakeWordEngineType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SecureConfigStore(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<LlmConfig> = _config.asStateFlow()

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        return runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "agydroid_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            context.getSharedPreferences("agydroid_fallback_prefs", Context.MODE_PRIVATE)
        }
    }

    private fun loadConfig(): LlmConfig {
        val providerName = prefs.getString(KEY_PROVIDER, LlmProvider.GEMINI.name)
        val provider = runCatching { LlmProvider.valueOf(providerName ?: "") }
            .getOrDefault(LlmProvider.GEMINI)
        val modeName = prefs.getString(KEY_EXEC_MODE, ExecutionMode.AUTONOMOUS.name)
        val mode = runCatching { ExecutionMode.valueOf(modeName ?: "") }
            .getOrDefault(ExecutionMode.AUTONOMOUS)
        val wwEngineName = prefs.getString(KEY_WW_ENGINE, WakeWordEngineType.ON_DEVICE_OPENWAKEWORD.name)
        val wwEngine = runCatching { WakeWordEngineType.valueOf(wwEngineName ?: "") }
            .getOrDefault(WakeWordEngineType.ON_DEVICE_OPENWAKEWORD)

        return LlmConfig(
            provider = provider,
            apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
            baseUrl = prefs.getString(KEY_BASE_URL, provider.defaultBaseUrl) ?: provider.defaultBaseUrl,
            modelName = prefs.getString(KEY_MODEL, provider.defaultModel) ?: provider.defaultModel,
            offlineModelPath = prefs.getString(KEY_OFFLINE_MODEL, "") ?: "",
            executionMode = mode,
            wakeWordEnabled = prefs.getBoolean(KEY_WW_ENABLED, false),
            wakeWordEngine = wwEngine,
            wakeWordSensitivity = prefs.getFloat(KEY_WW_SENSITIVITY, 0.55f),
            autoStartOnBoot = prefs.getBoolean(KEY_AUTO_BOOT, true),
            lockScreenPrivacyEnabled = prefs.getBoolean(KEY_LOCK_PRIVACY, true)
        )
    }

    fun updateConfig(updated: LlmConfig) {
        prefs.edit()
            .putString(KEY_PROVIDER, updated.provider.name)
            .putString(KEY_API_KEY, updated.apiKey.trim())
            .putString(KEY_BASE_URL, updated.baseUrl.trim())
            .putString(KEY_MODEL, updated.modelName.trim())
            .putString(KEY_OFFLINE_MODEL, updated.offlineModelPath.trim())
            .putString(KEY_EXEC_MODE, updated.executionMode.name)
            .putBoolean(KEY_WW_ENABLED, updated.wakeWordEnabled)
            .putString(KEY_WW_ENGINE, updated.wakeWordEngine.name)
            .putFloat(KEY_WW_SENSITIVITY, updated.wakeWordSensitivity.coerceIn(0.35f, 0.85f))
            .putBoolean(KEY_AUTO_BOOT, updated.autoStartOnBoot)
            .putBoolean(KEY_LOCK_PRIVACY, updated.lockScreenPrivacyEnabled)
            .apply()
        _config.value = updated
    }

    fun setExecutionMode(mode: ExecutionMode) {
        updateConfig(_config.value.copy(executionMode = mode))
    }

    companion object {
        private const val KEY_PROVIDER = "llm_provider"
        private const val KEY_API_KEY = "llm_api_key"
        private const val KEY_BASE_URL = "llm_base_url"
        private const val KEY_MODEL = "llm_model"
        private const val KEY_OFFLINE_MODEL = "offline_model_path"
        private const val KEY_EXEC_MODE = "execution_mode"
        private const val KEY_WW_ENABLED = "wakeword_enabled"
        private const val KEY_WW_ENGINE = "wakeword_engine"
        private const val KEY_WW_SENSITIVITY = "wakeword_sensitivity"
        private const val KEY_AUTO_BOOT = "wakeword_auto_boot"
        private const val KEY_LOCK_PRIVACY = "lock_screen_privacy"
    }
}
