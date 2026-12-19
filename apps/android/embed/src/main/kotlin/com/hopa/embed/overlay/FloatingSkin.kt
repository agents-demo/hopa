package com.hopa.embed.overlay

import com.hopa.capabilities.R as CapR

/**
 * Int-only skin so a host needs no :capabilities types; converted to
 * [EntrySkin] inside :embed. A zero [mascotWorking] reuses [mascot], and a
 * zero [openChatLabel] leaves the Result card with no "Open in" action.
 */
data class FloatingSkin @JvmOverloads constructor(
    val mascot: Int,
    val mascotWorking: Int = 0,
    val brand: Int,
    val accent: Int,
    val openChatLabel: Int = 0,
) {
    companion object {
        @JvmField
        val HOPA: FloatingSkin = FloatingSkin(
            mascot = CapR.drawable.hopa_mascot,
            mascotWorking = CapR.drawable.hopa_mascot,
            brand = CapR.string.overlay_brand,
            accent = 0xFFE86A2A.toInt(),
            openChatLabel = 0,
        )
    }
}
