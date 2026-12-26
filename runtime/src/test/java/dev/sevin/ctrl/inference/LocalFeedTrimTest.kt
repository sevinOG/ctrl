package dev.sevin.ctrl.inference

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFeedTrimTest {
    @Test
    fun keepsActionableNodesAndTruncatesText() {
        val feed = """
            {"pkg":"com.android.chrome","nodes":[
              {"i":1,"c":"Button","t":"A very long label that should be cut down for the local context window","clk":1},
              {"i":2,"c":"TextView","t":"static caption"},
              {"i":3,"c":"EditText","t":"Search","ed":1},
              {"i":4,"c":"Button","t":"Download","clk":1}
            ]}
        """.trimIndent()
        val trimmed = LocalFeedTrim.trim(feed, topN = 2, textLimit = 16)
        assertTrue(trimmed.contains("\"i\":3") || trimmed.contains("\"i\":1") || trimmed.contains("\"i\":4"))
        assertFalse(trimmed.contains("should be cut down"))
        assertTrue(trimmed.length < feed.length)
    }
}
