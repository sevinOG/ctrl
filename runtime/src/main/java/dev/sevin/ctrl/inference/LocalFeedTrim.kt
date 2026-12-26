package dev.sevin.ctrl.inference

object LocalFeedTrim {
    const val DEFAULT_TOP_N = 24
    const val TEXT_LIMIT = 48

    fun trim(feedJson: String, topN: Int = DEFAULT_TOP_N, textLimit: Int = TEXT_LIMIT): String {
        val nodes = extractNodes(feedJson)
        if (nodes.isEmpty()) return feedJson.take(1200)
        val ranked = nodes.sortedByDescending { score(it) }.take(topN.coerceAtLeast(1))
        val kept = ranked.sortedBy { it.index }
        return buildString {
            append("{\"n\":").append(kept.size).append(",\"nodes\":[")
            kept.forEachIndexed { i, node ->
                if (i > 0) append(',')
                append(node.compact(textLimit))
            }
            append("]}")
        }
    }

    private data class NodeBits(
        val index: Int,
        val raw: String,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
    ) {
        fun compact(limit: Int): String {
            val text = field("t") ?: field("text")
            val desc = field("d") ?: field("desc")
            val clipped = (text ?: desc).orEmpty().take(limit)
            return buildString {
                append("{\"i\":").append(index)
                if (clipped.isNotBlank()) append(",\"t\":\"").append(escape(clipped)).append('"')
                if (clickable) append(",\"clk\":1")
                if (editable) append(",\"ed\":1")
                if (scrollable) append(",\"scr\":1")
                append('}')
            }
        }

        private fun field(key: String): String? {
            val needle = "\"$key\":\""
            val start = raw.indexOf(needle)
            if (start < 0) return null
            val from = start + needle.length
            val end = raw.indexOf('"', from)
            if (end < 0) return null
            return raw.substring(from, end)
        }
    }

    private fun score(node: NodeBits): Int {
        var s = 0
        if (node.clickable) s += 4
        if (node.editable) s += 5
        if (node.scrollable) s += 2
        if (node.raw.contains("\"t\":\"") || node.raw.contains("\"text\":\"")) s += 1
        return s
    }

    private fun extractNodes(json: String): List<NodeBits> {
        val out = mutableListOf<NodeBits>()
        var search = 0
        while (true) {
            val iPos = json.indexOf("\"i\":", search)
            if (iPos < 0) break
            val start = json.lastIndexOf('{', iPos)
            val end = json.indexOf('}', iPos)
            if (start < 0 || end < 0) break
            val raw = json.substring(start, end + 1)
            val index = raw.substringAfter("\"i\":").takeWhile { it.isDigit() || it == '-' }.toIntOrNull()
            if (index != null) {
                out += NodeBits(
                    index = index,
                    raw = raw,
                    clickable = raw.contains("\"clk\":1") || raw.contains("\"clickable\":true"),
                    editable = raw.contains("\"ed\":1") || raw.contains("\"editable\":true"),
                    scrollable = raw.contains("\"scr\":1") || raw.contains("\"scrollable\":true"),
                )
            }
            search = end + 1
        }
        return out
    }

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("\"", "\\\"")
}
