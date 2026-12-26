package dev.sevin.ctrl.ui

object ChatBubbleStyle {
    const val COLLAPSE_CHARS = 180

    fun isUser(role: String): Boolean = role.equals("user", ignoreCase = true)

    fun isSystem(role: String): Boolean =
        role.equals("system", ignoreCase = true) || role.equals("report", ignoreCase = true)

    fun alignEnd(role: String): Boolean = isUser(role)

    fun isRunReport(text: String): Boolean =
        text.startsWith("Run report") || text.contains("\nstop:")

    fun needsCollapse(role: String, text: String): Boolean =
        isSystem(role) && (text.length > COLLAPSE_CHARS || isRunReport(text))

    fun visibleText(role: String, text: String, expanded: Boolean): String {
        if (!needsCollapse(role, text) || expanded) return text
        val first = text.lineSequence().firstOrNull().orEmpty().ifBlank { text }
        return if (first.length <= COLLAPSE_CHARS) first else first.take(COLLAPSE_CHARS - 1) + "…"
    }
}
