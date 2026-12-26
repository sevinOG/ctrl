package dev.sevin.ctrl.models

data class CatalogModel(
    val id: String,
    val title: String,
    val subtitle: String,
    val repo: String,
    val filename: String,
    val runtime: String,
    val sizeBytes: Long,
    val sha256: String = "",
    val gated: Boolean = false,
) {
    val resolveUrl: String
        get() = "https://huggingface.co/$repo/resolve/main/$filename"
}

object ModelCatalog {
    val recommended: List<CatalogModel> = listOf(
        CatalogModel(
            id = "qwen3-1.7b-q4",
            title = "Qwen3 1.7B Instruct",
            subtitle = "Q4_K_M GGUF · about 1.1 GB · llama.cpp",
            repo = "unsloth/Qwen3-1.7B-GGUF",
            filename = "Qwen3-1.7B-Q4_K_M.gguf",
            runtime = "llama.cpp",
            sizeBytes = 1_107_409_472L,
            sha256 = "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
        ),
        CatalogModel(
            id = "qwen25-3b-q4",
            title = "Qwen2.5 3B Instruct",
            subtitle = "Q4_K_M GGUF · about 2.0 GB · llama.cpp",
            repo = "Qwen/Qwen2.5-3B-Instruct-GGUF",
            filename = "qwen2.5-3b-instruct-q4_k_m.gguf",
            runtime = "llama.cpp",
            sizeBytes = 2_104_932_768L,
            sha256 = "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
        ),
        CatalogModel(
            id = "gemma3n-e2b-litert",
            title = "Gemma 3n E2B",
            subtitle = "LiteRT-LM int4 · about 3.4 GB · GPU when LiteRT-LM is linked",
            repo = "google/gemma-3n-E2B-it-litert-lm",
            filename = "gemma-3n-E2B-it-int4.litertlm",
            runtime = "litert-lm",
            sizeBytes = 3_655_827_456L,
            gated = true,
        ),
    )

    fun byId(id: String): CatalogModel? = recommended.firstOrNull { it.id == id }
}
