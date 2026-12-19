package com.hopa.embed.overlay

/**
 * Builds the server's screen context from the active window only when allowed
 * (FR-643): app label, visible texts and descriptions in reading order,
 * password and sensitive nodes skipped, at most 4,000 characters. Nothing is
 * logged or stored; the result is passed straight to the host answer port.
 */
class ScreenTextReader(
    private val roots: () -> List<ScreenTextNode>?,
) {
    fun read(appLabel: String?): String? {
        val tree = roots() ?: return null
        val lines = mutableListOf<String>()
        appLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it }
        tree.forEach { collect(it, lines) }
        val joined = lines.joinToString("\n").trim()
        return joined.take(MAX_CHARS).takeIf { it.isNotEmpty() }
    }

    private fun collect(node: ScreenTextNode, lines: MutableList<String>) {
        if (node.password || node.sensitive) return
        node.text?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it }
        node.description?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += it }
        node.children.forEach { collect(it, lines) }
    }

    internal companion object {
        const val MAX_CHARS = 4_000
    }
}
