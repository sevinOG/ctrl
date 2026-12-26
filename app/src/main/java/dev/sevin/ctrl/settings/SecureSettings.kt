package dev.sevin.ctrl.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import dev.sevin.ctrl.provider.ProviderConfig
import dev.sevin.ctrl.provider.ProviderId

class SecureSettings(context: Context) {
    private val app = context.applicationContext
    private val prefs: SharedPreferences =
        app.getSharedPreferences("ctrl_settings", Context.MODE_PRIVATE)
    private val secrets: SharedPreferences = EncryptedSharedPreferences.create(
        "ctrl_secrets",
        MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
        app,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var onboardingDone: Boolean
        get() = prefs.getBoolean("onboarding_done", false)
        set(value) { prefs.edit().putBoolean("onboarding_done", value).apply() }

    var selectedProvider: ProviderId
        get() = ProviderId.fromStorage(prefs.getString("provider", ProviderId.WAERHOUSE.storageKey))
        set(value) { prefs.edit().putString("provider", value.storageKey).apply() }

    var screenshotsEnabled: Boolean
        get() = prefs.getBoolean("screenshots", true)
        set(value) { prefs.edit().putBoolean("screenshots", value).apply() }

    var maxSteps: Int
        get() = prefs.getInt("max_steps", 12).coerceIn(1, 40)
        set(value) { prefs.edit().putInt("max_steps", value.coerceIn(1, 40)).apply() }

    var sparseThreshold: Int
        get() = prefs.getInt("sparse_threshold", 6).coerceIn(1, 40)
        set(value) { prefs.edit().putInt("sparse_threshold", value.coerceIn(1, 40)).apply() }

    var waerhouseUrl: String
        get() = prefs.getString("waer_url", "") ?: ""
        set(value) { prefs.edit().putString("waer_url", value.trim()).apply() }

    var ggufUri: String
        get() = prefs.getString("gguf_uri", "") ?: ""
        set(value) { prefs.edit().putString("gguf_uri", value).apply() }

    var contextSize: Int
        get() = prefs.getInt("ctx", 2048).coerceIn(256, 8192)
        set(value) { prefs.edit().putInt("ctx", value.coerceIn(256, 8192)).apply() }

    var threads: Int
        get() = prefs.getInt("threads", 4).coerceIn(1, 16)
        set(value) { prefs.edit().putInt("threads", value.coerceIn(1, 16)).apply() }

    var gpuLayers: Int
        get() = prefs.getInt("gpu_layers", 0).coerceIn(0, 128)
        set(value) { prefs.edit().putInt("gpu_layers", value.coerceIn(0, 128)).apply() }

    fun apiKey(provider: ProviderId): String =
        secrets.getString("key_${provider.storageKey}", "") ?: ""

    fun setApiKey(provider: ProviderId, key: String) {
        secrets.edit().putString("key_${provider.storageKey}", key.trim()).apply()
    }

    fun model(provider: ProviderId): String =
        prefs.getString("model_${provider.storageKey}", "") ?: ""

    fun setModel(provider: ProviderId, model: String) {
        prefs.edit().putString("model_${provider.storageKey}", model.trim()).apply()
    }

    fun cachedModelsJson(provider: ProviderId): String =
        prefs.getString("models_${provider.storageKey}", "") ?: ""

    fun setCachedModelsJson(provider: ProviderId, json: String) {
        prefs.edit().putString("models_${provider.storageKey}", json).apply()
    }

    fun currentConfig(): ProviderConfig {
        val provider = selectedProvider
        return ProviderConfig(
            provider = provider,
            apiKey = apiKey(provider),
            model = model(provider),
            baseUrl = waerhouseUrl,
            ggufUri = ggufUri,
            contextSize = contextSize,
            threads = threads,
            gpuLayers = gpuLayers,
        )
    }
}
