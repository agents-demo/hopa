package com.hopa.wear

import android.app.PendingIntent
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/**
 * The watch face slot: "HOPA" as the title and the run's state as the text.
 * The data comes from the same cache the app and the tile read, so a run that
 * started on the phone shows up without opening anything.
 */
class HopaComplication : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.SHORT_TEXT) return null
        return data("Ready")
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.SHORT_TEXT) return null
        val status = WatchCache.load(this)?.let(WearWire::parse)
        val text = when (status?.state) {
            WearWire.WORKING -> WatchFormat.elapsed(
                status.startedAt,
                System.currentTimeMillis(),
            )
            WearWire.NEEDS -> "Needs you"
            else -> "Ready"
        }
        return data(text)
    }

    private fun data(text: String): ComplicationData {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, WearMainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return ShortTextComplicationData.Builder(
            PlainComplicationText.Builder(text).build(),
            PlainComplicationText.Builder("HOPA $text").build(),
        )
            .setTitle(PlainComplicationText.Builder("HOPA").build())
            .setTapAction(open)
            .build()
    }
}
