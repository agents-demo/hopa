package com.hopa.capabilities.accessibility.overlay

import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.hopa.capabilities.R

/**
 * The narrow host skin for the floating entry: mascot images, brand name,
 * accent colour and optional result action label. HOPA's own values are
 * [HOPA]; every other field stays an overlay resource so HOPA's look is the
 * unchanged default.
 */
data class EntrySkin(
    @DrawableRes val mascot: Int,
    @DrawableRes val mascotWorking: Int,
    @StringRes val brand: Int,
    @ColorInt val accent: Int,
    @StringRes val openChatLabel: Int? = null,
) {
    companion object {
        /** Today's `hopa_accent` value; EntrySkin carries a resolved colour int. */
        private val HOPA_ACCENT: Int = 0xFFE86A2A.toInt()

        @JvmField
        val HOPA: EntrySkin = EntrySkin(
            mascot = R.drawable.hopa_mascot,
            mascotWorking = R.drawable.hopa_mascot,
            brand = R.string.overlay_brand,
            accent = HOPA_ACCENT,
            openChatLabel = null,
        )
    }
}
