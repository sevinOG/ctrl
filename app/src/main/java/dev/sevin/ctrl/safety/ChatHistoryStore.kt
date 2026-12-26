package dev.sevin.ctrl.safety

import dev.sevin.ctrl.ChatMessage
import org.json.JSONObject
import java.io.File

/**
 * Text-only chat history. Images and base64 payloads are never written.
 */
class ChatHistoryStore(private val file: File) {
    @Synchronized
    fun load(): List<ChatMessage> {
        if (!file.exists()) return emptyList()
        val out = mutableListOf<ChatMessage>()
        file.forEachLine { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEachLine
            try {
                val obj = JSONObject(trimmed)
                val role = obj.optString("role")
                val text = sanitize(obj.optString("text"))
                if (role.isNotBlank() && text.isNotBlank()) {
                    out += ChatMessage(role, text)
                }
            } catch (_: Exception) {
            }
        }
        return if (out.size > MAX_MESSAGES) out.takeLast(MAX_MESSAGES) else out
    }

    @Synchronized
    fun append(message: ChatMessage) {
        val safe = ChatMessage(message.role, sanitize(message.text))
        if (safe.text.isBlank()) return
        file.parentFile?.mkdirs()
        val line = JSONObject()
            .put("role", safe.role)
            .put("text", safe.text)
            .toString()
        file.appendText(line + "\n")
        trimIfNeeded()
    }

    @Synchronized
    fun replaceAll(messages: List<ChatMessage>) {
        file.parentFile?.mkdirs()
        val body = messages.takeLast(MAX_MESSAGES).joinToString("\n") { msg ->
            JSONObject()
                .put("role", msg.role)
                .put("text", sanitize(msg.text))
                .toString()
        }
        file.writeText(if (body.isEmpty()) "" else body + "\n")
    }

    @Synchronized
    fun clear() {
        if (file.exists()) file.writeText("")
    }

    private fun trimIfNeeded() {
        if (!file.exists() || file.length() < TRIM_BYTES) return
        replaceAll(load())
    }

    companion object {
        const val MAX_MESSAGES = 400
        private const val TRIM_BYTES = 512_000L
        private val DATA_URI = Regex("data:image/[a-zA-Z0-9.+-]+;base64,[A-Za-z0-9+/=\\s]+")
        private val LONG_B64 = Regex("(?:[A-Za-z0-9+/]{80,}={0,2})")

        fun sanitize(text: String): String {
            var out = DATA_URI.replace(text, "[image omitted]")
            if (out.length > 8_000) {
                out = LONG_B64.replace(out, "[image omitted]")
            }
            return out.take(8_000)
        }
    }
}
