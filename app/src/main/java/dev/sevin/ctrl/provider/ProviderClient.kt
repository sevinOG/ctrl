package dev.sevin.ctrl.provider

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ProviderClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    fun testKey(config: ProviderConfig): KeyCheckResult {
        if (config.provider == ProviderId.LOCAL) {
            return if (config.ggufUri.isNotBlank()) {
                KeyCheckResult(true, "GGUF selected")
            } else {
                KeyCheckResult(false, "Pick a GGUF file")
            }
        }
        ProviderParsers.validateConfig(config)?.let { return KeyCheckResult(false, it) }
        val url = ProviderEndpoints.keyCheckUrl(config)
        val req = Request.Builder().url(url).get().applyAuth(config).build()
        return try {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                // Guard: a public catalog must never count as an OpenRouter key check.
                if (config.provider == ProviderId.OPENROUTER &&
                    url.endsWith("/models")
                ) {
                    return KeyCheckResult(false, "Refusing to treat a public model list as a key check")
                }
                ProviderParsers.parseKeyCheck(config.provider, resp.code, body)
            }
        } catch (e: Exception) {
            KeyCheckResult(false, e.message ?: "Network error")
        }
    }

    fun listModels(config: ProviderConfig): List<ModelInfo> {
        if (config.provider == ProviderId.LOCAL) return emptyList()
        val url = ProviderEndpoints.modelsUrl(config)
        val req = Request.Builder().url(url).get().applyAuth(config).build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Model list failed (HTTP ${resp.code})")
            }
            return ProviderParsers.parseModels(config.provider, body)
        }
    }

    fun chat(
        config: ProviderConfig,
        messages: JSONArray,
        tools: JSONArray?,
        imageJpegBase64: String?,
    ): String {
        val base = ProviderEndpoints.chatBase(config)
        val payload = JSONObject()
            .put("model", config.model)
            .put("messages", messages)
            .put("temperature", 0.2)
        if (tools != null) payload.put("tools", tools)
        if (imageJpegBase64 != null) {
            attachVision(payload, messages, imageJpegBase64)
        }
        val req = Request.Builder()
            .url("$base/chat/completions")
            .post(payload.toString().toRequestBody(JSON))
            .applyAuth(config)
            .header("Content-Type", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Chat failed (HTTP ${resp.code}): ${body.take(240)}")
            }
            return body
        }
    }

    private fun attachVision(payload: JSONObject, messages: JSONArray, jpegB64: String) {
        if (messages.length() == 0) return
        val last = messages.getJSONObject(messages.length() - 1)
        val text = last.optString("content")
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", text))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$jpegB64")),
            )
        last.put("content", content)
        payload.put("messages", messages)
    }

    private fun Request.Builder.applyAuth(config: ProviderConfig): Request.Builder {
        if (config.apiKey.isNotBlank()) {
            header("Authorization", "Bearer ${config.apiKey}")
        }
        if (config.provider == ProviderId.OPENROUTER) {
            header("HTTP-Referer", "https://dev.sevin.ctrl")
            header("X-Title", "CTRL")
        }
        return this
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
