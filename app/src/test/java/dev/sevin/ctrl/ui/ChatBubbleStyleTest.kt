package dev.sevin.ctrl.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBubbleStyleTest {
    @Test
    fun userBubblesAlignEndAndSystemCardsCollapse() {
        assertTrue(ChatBubbleStyle.alignEnd("user"))
        assertFalse(ChatBubbleStyle.alignEnd("assistant"))
        assertTrue(ChatBubbleStyle.isSystem("system"))
        val report = "Run report\nstop: done\nsteps used: 4\n" + "detail ".repeat(40)
        assertTrue(ChatBubbleStyle.needsCollapse("system", report))
        assertEquals("Run report", ChatBubbleStyle.visibleText("system", report, expanded = false))
        assertEquals(report, ChatBubbleStyle.visibleText("system", report, expanded = true))
        assertEquals("hello", ChatBubbleStyle.visibleText("user", "hello", expanded = false))
    }
}
