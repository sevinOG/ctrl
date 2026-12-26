package dev.sevin.ctrl.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun recommendedModelsAreUnbundledHuggingFaceFiles() {
        assertEquals(3, ModelCatalog.recommended.size)
        ModelCatalog.recommended.forEach { model ->
            assertTrue(model.resolveUrl.startsWith("https://huggingface.co/"))
            assertTrue(model.resolveUrl.contains("/resolve/main/"))
            assertTrue(model.sizeBytes > 1_000_000_000L)
        }
        assertTrue(ModelCatalog.byId("qwen3-1.7b-q4")!!.filename.endsWith(".gguf"))
        assertEquals(64, ModelCatalog.byId("qwen3-1.7b-q4")!!.sha256.length)
        assertEquals(64, ModelCatalog.byId("qwen25-3b-q4")!!.sha256.length)
        assertTrue(ModelCatalog.byId("gemma3n-e2b-litert")!!.gated)
    }
}
