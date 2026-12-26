package dev.sevin.ctrl.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Sha256CheckTest {
    @Test
    fun hashesAndRejectsMismatch() {
        val file = File.createTempFile("ctrl-sha", ".bin")
        file.writeText("ctrl-model")
        val hex = Sha256Check.hex(file)
        assertTrue(hex.length == 64)
        assertTrue(Sha256Check.matches(file, hex))
        assertFalse(Sha256Check.matches(file, "00"))
        file.delete()
    }
}
