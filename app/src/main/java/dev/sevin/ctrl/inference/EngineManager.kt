package dev.sevin.ctrl.inference

import android.content.ComponentCallbacks2
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import dev.sevin.ctrl.settings.SecureSettings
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

    fun onLowMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            Thread { kotlinx.coroutines.runBlocking { llama.unload() } }.start()
        }
    }

    fun touch() {
        idleUnload?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            Thread { kotlinx.coroutines.runBlocking { llama.unload() } }.start()
        }
        idleUnload = task
        handler.postDelayed(task, IDLE_MS)
    }

    suspend fun ensureLoaded(settings: SecureSettings) {
        val uri = settings.ggufUri
        if (uri.isBlank()) throw IllegalStateException("Pick a GGUF file in Settings")
        val path = resolveGgufPath(uri)
        llama.load(
            EngineLoadConfig(
                modelPath = path,
                contextSize = settings.contextSize,
                threads = settings.threads,
                gpuLayers = settings.gpuLayers,
            ),
        )
        touch()
    }

    private fun resolveGgufPath(uriString: String): String {
        if (uriString.startsWith("/")) return uriString
        val uri = Uri.parse(uriString)
        ggufFd?.close()
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("Cannot open GGUF")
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
