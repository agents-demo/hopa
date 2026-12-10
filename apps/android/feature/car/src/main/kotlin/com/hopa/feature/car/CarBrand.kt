package com.hopa.feature.car

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.ForegroundCarColorSpan
import androidx.core.graphics.drawable.IconCompat
import android.text.SpannableString
import android.text.Spanned

/** One place for HOPA's car identity: colours, mascot, icons and accented text. */
object CarBrand {
    val accent: CarColor = CarColor.createCustom(0xFFF08A3C.toInt(), 0xFFFFB067.toInt())
    val live: CarColor = CarColor.createCustom(0xFF2B7D57.toInt(), 0xFF74D3A2.toInt())
    val muted: CarColor = CarColor.createCustom(0xFF6F7477.toInt(), 0xFF9CA1A4.toInt())

    fun mascot(context: Context): CarIcon = CarIcon.Builder(
        IconCompat.createWithResource(context, R.drawable.hopa_mascot),
    ).build()

    fun icon(
        context: Context,
        @DrawableRes resource: Int,
        tint: CarColor? = null,
    ): CarIcon {
        val builder = CarIcon.Builder(IconCompat.createWithResource(context, resource))
        if (tint != null) builder.setTint(tint)
        return builder.build()
    }

    /** A whole string in HOPA's accent colour. */
    fun accentText(value: String): CarText = spanned(value, 0, value.length, accent)

    /** A string with one accented slice, such as the ETA or the price. */
    fun accentSlice(value: String, start: Int, end: Int): CarText {
        if (start !in 0..value.length || end !in start..value.length) {
            return CarText.Builder(value).build()
        }
        return spanned(value, start, end, accent)
    }

    fun text(value: String): CarText = CarText.Builder(value).build()

    private fun spanned(
        value: String,
        start: Int,
        end: Int,
        color: CarColor,
    ): CarText {
        val spannable = SpannableString(value)
        spannable.setSpan(
            ForegroundCarColorSpan.create(color),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        return CarText.Builder(spannable).build()
    }
}
