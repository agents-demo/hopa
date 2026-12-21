package com.hopa.embed.overlay

import android.view.accessibility.AccessibilityNodeInfo
import com.hopa.capabilities.accessibility.state.HopaAccessibilityService

/** Reads the active application window into [ScreenTextNode]s; never logs. */
internal object AndroidScreenTextSource {
    fun read(): List<ScreenTextNode>? {
        val root = runCatching { HopaAccessibilityService.instance?.activeRoot() }.getOrNull()
            ?: return null
        return listOf(convert(root))
    }

    private fun convert(info: AccessibilityNodeInfo): ScreenTextNode {
        val password = runCatching { info.isPassword }.getOrDefault(false)
        val sensitive = runCatching {
            val method = AccessibilityNodeInfo::class.java.getMethod("isSensitive")
            method.invoke(info) as? Boolean ?: false
        }.getOrDefault(false)
        val visible = runCatching { info.isVisibleToUser }.getOrDefault(true)
        if (password || sensitive) {
            return ScreenTextNode(password = password, sensitive = sensitive)
        }
        val children = if (!visible) {
            emptyList()
        } else {
            (0 until runCatching { info.childCount }.getOrDefault(0)).mapNotNull { index ->
                runCatching { info.getChild(index) }.getOrNull()?.let(::convert)
            }
        }
        return ScreenTextNode(
            text = if (visible) runCatching { info.text?.toString() }.getOrNull() else null,
            description = if (visible) {
                runCatching { info.contentDescription?.toString() }.getOrNull()
            } else {
                null
            },
            password = false,
            sensitive = false,
            children = children,
        )
    }
}
