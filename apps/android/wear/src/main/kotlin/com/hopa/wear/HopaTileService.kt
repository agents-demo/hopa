package com.hopa.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * One swipe from the watch face: the run state and a way in. The tile reads the
 * same cache the app does, and [WatchStateService] asks for an update whenever
 * the phone says something new.
 */
class HopaTileService : TileService() {
    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> {
        val status = WatchCache.load(this)?.let(WearWire::parse)
        return Futures.immediateFuture(
            TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES_VERSION)
                .setTileTimeline(
                    TimelineBuilders.Timeline.Builder()
                        .addTimelineEntry(
                            TimelineBuilders.TimelineEntry.Builder()
                                .setLayout(
                                    LayoutElementBuilders.Layout.Builder()
                                        .setRoot(layout(status))
                                        .build(),
                                )
                                .build(),
                        )
                        .build(),
                )
                .build(),
        )
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = Futures.immediateFuture(
        ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build(),
    )

    private fun layout(status: WearWire.Status?): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHeight(DimensionBuilders.expand())
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(ColorBuilders.argb(INK))
                            .build(),
                    )
                    .setClickable(click("open", app()))
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Column.Builder()
                    .setWidth(DimensionBuilders.wrap())
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(text("HOPA", 12f, ACCENT, 600))
                    .addContent(
                        LayoutElementBuilders.Spacer.Builder()
                            .setHeight(DimensionBuilders.dp(4f))
                            .build(),
                    )
                    .addContent(text(label(status), 14f, CREAM, 500))
                    .addContent(
                        LayoutElementBuilders.Spacer.Builder()
                            .setHeight(DimensionBuilders.dp(8f))
                            .build(),
                    )
                    .addContent(askButton())
                    .build(),
            )
            .build()

    private fun text(value: String, size: Float, color: Int, weight: Int) =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(2)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(DimensionBuilders.sp(size))
                    .setWeight(weight)
                    .setColor(ColorBuilders.argb(color))
                    .build(),
            )
            .build()

    private fun askButton(): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.dp(96f))
            .setHeight(DimensionBuilders.dp(34f))
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(ColorBuilders.argb(ACCENT))
                            .setCorner(
                                ModifiersBuilders.Corner.Builder()
                                    .setRadius(DimensionBuilders.dp(17f))
                                    .build(),
                            )
                            .build(),
                    )
                    .setClickable(
                        click("ask", app(ActionBuilders.AndroidStringExtra.Builder().setValue("1").build())),
                    )
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Column.Builder()
                    .setWidth(DimensionBuilders.expand())
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(text("Ask", 13f, INK_TEXT, 600))
                    .build(),
            )
            .build()

    private fun app(extra: ActionBuilders.AndroidExtra? = null): ActionBuilders.AndroidActivity {
        val builder = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(PACKAGE)
            .setClassName(ACTIVITY)
        if (extra != null) {
            builder.addKeyToExtraMapping(VOICE_EXTRA, extra)
        }
        return builder.build()
    }

    private fun click(id: String, activity: ActionBuilders.AndroidActivity) =
        ModifiersBuilders.Clickable.Builder()
            .setId(id)
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(activity)
                    .build(),
            )
            .build()

    private fun label(status: WearWire.Status?): String = when (status?.state) {
        WearWire.WORKING -> status.line.ifBlank { "HOPA is working" }
        WearWire.NEEDS -> "Needs your OK"
        WearWire.IDLE -> "Ready when you are"
        else -> "Waiting for the phone"
    }

    private companion object {
        const val RESOURCES_VERSION = "1"
        const val PACKAGE = "com.hopa.android"
        const val ACTIVITY = "com.hopa.wear.WearMainActivity"
        const val VOICE_EXTRA = "hopa.voice"

        val INK = 0xFF0B0A09.toInt()
        val CREAM = 0xFFF4F1E9.toInt()
        val ACCENT = 0xFFFF8A4C.toInt()
        val INK_TEXT = 0xFF201006.toInt()
    }
}
