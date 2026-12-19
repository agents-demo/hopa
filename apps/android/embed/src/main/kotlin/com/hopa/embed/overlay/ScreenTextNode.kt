package com.hopa.embed.overlay

/** One visible node of the active window, reduced to what the server may see. */
data class ScreenTextNode(
    val text: String? = null,
    val description: String? = null,
    val password: Boolean = false,
    val sensitive: Boolean = false,
    val children: List<ScreenTextNode> = emptyList(),
)
