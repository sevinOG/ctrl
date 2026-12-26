package dev.sevin.ctrl.inference

internal object LlamaNative {
    @Volatile
    var loadedLibrary: Boolean = false
        private set

    init {
        try {
            System.loadLibrary("ctrl_llama")
            loadedLibrary = true
        } catch (_: UnsatisfiedLinkError) {
            loadedLibrary = false
        }
    }

    external fun nativeInit()
    external fun nativeLoad(path: String, nCtx: Int, nThreads: Int, nGpuLayers: Int): Boolean
    external fun nativeUnload()
    external fun nativeIsLoaded(): Boolean
    external fun nativeGenerate(
        prompt: String,
        grammar: String?,
        maxTokens: Int,
        temperature: Float,
        callback: TokenCallback,
    ): String
    external fun nativeStop()
    external fun nativeRssBytes(): Long
    external fun nativeBackendInfo(): String

    fun interface TokenCallback {
        fun onToken(piece: String)
    }
}
