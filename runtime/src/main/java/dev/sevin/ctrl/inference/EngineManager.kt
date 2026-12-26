package dev.sevin.ctrl.inference

import android.content.ComponentCallbacks2
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.File

class EngineManager(private val context: Context) {
    val llama = LlamaCppEngine(context)
    val stubs: List<InferenceEngine> = listOf(
        MediaPipeEngine(),
        LiteRtLmEngine(),
        MlcEngine(),
        QnnEngine(),
    )

    private val handler = Handler(Looper.getMainLooper())
    private var idleUnload: Runnable? = null
    private var ggufFd: ParcelFileDescriptor? = null
    @Volatile
    private var holdWarm = false

    fun onLowMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !holdWarm) {
            Thread { kotlinx.coroutines.runBlocking { llama.unload() } }.start()
        }
    }

    fun setHoldWarm(hold: Boolean) {
        holdWarm = hold
        if (hold) {
            idleUnload?.let { handler.removeCallbacks(it) }
        } else {
            touch()
        }
    }

    fun touch() {
        if (holdWarm) return
        idleUnload?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            Thread { kotlinx.coroutines.runBlocking { llama.unload() } }.start()
        }
        idleUnload = task
        handler.postDelayed(task, IDLE_MS)
    }

    suspend fun ensureLoaded(
        modelUri: String,
        contextSize: Int,
        threads: Int,
        gpuLayers: Int,
        backend: String,
    ) {
        if (modelUri.isBlank()) throw IllegalStateException("Download or import a model first")
        val path = resolveModelPath(modelUri)
        val want = EngineLoadConfig(
            modelPath = path,
            contextSize = contextSize,
            threads = threads,
            gpuLayers = gpuLayers,
            backend = backend,
        )
        if (llama.isLoaded && llama.matches(want)) {
            touch()
            return
        }
        llama.load(want)
        touch()
    }

    fun resolveModelPath(uriString: String): String {
        if (uriString.startsWith("/")) return uriString
        val uri = Uri.parse(uriString)
        ggufFd?.close()
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("Cannot open model")
        ggufFd = pfd
        val proc = "/proc/self/fd/${pfd.fd}"
        if (File(proc).exists()) return proc
        val dest = File(context.filesDir, "model.gguf")
        context.contentResolver.openInputStream(uri).use { input ->
            dest.outputStream().use { output -> input!!.copyTo(output) }
        }
        return dest.absolutePath
    }

    companion object {
        const val IDLE_MS = 90_000L
    }
}

fun LlamaCppEngine.matches(want: EngineLoadConfig): Boolean {
    val stats = stats()
    val wantGpu = if (want.backend == "cpu") 0 else want.gpuLayers.let { if (it > 0) it else 99 }
    return stats.loaded &&
        stats.contextSize == want.contextSize &&
        stats.threads == want.threads &&
        stats.gpuLayers == wantGpu
}
