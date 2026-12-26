package dev.sevin.ctrl.inference

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LlamaCppEngine(private val context: Context) : InferenceEngine {
    override val id: String = "llama.cpp"
    override val displayName: String = "llama.cpp"
    override val available: Boolean get() = LlamaNative.loadedLibrary
    override val supportsGrammar: Boolean = true
    override val supportsVision: Boolean = false

    @Volatile
    override var isLoaded: Boolean = false
        private set

    private val mutex = Mutex()
    private var lastConfig: EngineLoadConfig? = null

    init {
        if (LlamaNative.loadedLibrary) {
            runCatching { LlamaNative.nativeInit() }
        }
    }

    override suspend fun load(config: EngineLoadConfig) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!LlamaNative.loadedLibrary) {
                throw EngineUnavailableException("llama.cpp native library is not loaded on this ABI")
            }
            if (isLoaded) LlamaNative.nativeUnload()
            val ok = LlamaNative.nativeLoad(
                config.modelPath,
                config.contextSize,
                config.threads,
                config.gpuLayers,
            )
            if (!ok) throw IllegalStateException("Failed to load GGUF: ${config.modelPath}")
            lastConfig = config
            isLoaded = true
        }
    }

    override suspend fun unload() = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (LlamaNative.loadedLibrary) LlamaNative.nativeUnload()
            isLoaded = false
        }
    }

    override suspend fun generate(request: GenerateRequest, onEvent: (GenerateEvent) -> Unit) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                if (!isLoaded) {
                    onEvent(GenerateEvent.Failed("Local model is not loaded"))
                    return@withContext
                }
                val prompt = formatPrompt(request.messages)
                try {
                    val text = LlamaNative.nativeGenerate(
                        prompt,
                        request.grammar,
                        request.maxTokens,
                        request.temperature,
                    ) { piece -> onEvent(GenerateEvent.Token(piece)) }
                    onEvent(GenerateEvent.Completed(text))
                } catch (e: Exception) {
                    onEvent(GenerateEvent.Failed(e.message ?: "generate failed"))
                }
            }
        }
    }

    fun stop() {
        if (LlamaNative.loadedLibrary) LlamaNative.nativeStop()
    }

    override fun stats(): EngineStats {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "none"
                PowerManager.THERMAL_STATUS_LIGHT -> "light"
                PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "severe"
                PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
                else -> "unknown"
            }
        } else {
            "unsupported"
        }
        val rss = if (LlamaNative.loadedLibrary) LlamaNative.nativeRssBytes() else 0L
        val cfg = lastConfig
        return EngineStats(
            loaded = isLoaded,
            backend = id,
            rssBytes = rss,
            thermalStatus = thermal,
            contextSize = cfg?.contextSize ?: 0,
            threads = cfg?.threads ?: 0,
            gpuLayers = cfg?.gpuLayers ?: 0,
        )
    }

    companion object {
        fun formatPrompt(messages: List<ChatTurn>): String {
            val sb = StringBuilder()
            for (m in messages) {
                sb.append("<|").append(m.role).append("|>\n")
                sb.append(m.content).append('\n')
            }
            sb.append("<|assistant|>\n")
            return sb.toString()
        }

        const val TOOL_GRAMMAR = """
root ::= object
object ::= "{" ws "\"tool\"" ws ":" ws toolname ws "," ws "\"arguments\"" ws ":" ws args ws "}"
toolname ::= "\"tap\"" | "\"type\"" | "\"swipe\"" | "\"scroll\"" | "\"global\"" | "\"open_app\"" | "\"launch_app\"" | "\"open_url\"" | "\"download_url\"" | "\"scroll_to\"" | "\"wait_for\"" | "\"wait\"" | "\"screenshot\"" | "\"ask_user\"" | "\"done\"" | "\"reply\"" | "\"diagnostics\""
args ::= "{" ws (pair (ws "," ws pair)*)? ws "}"
pair ::= string ws ":" ws value
value ::= string | number | "true" | "false" | "null"
string ::= "\"" chars "\""
chars ::= [^"\\]*
number ::= "-"? [0-9]+
ws ::= [ \t\n]*
"""
    }
}
