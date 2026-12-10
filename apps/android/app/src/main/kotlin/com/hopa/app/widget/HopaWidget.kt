package com.hopa.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hopa.app.MainActivity
import com.hopa.app.service.WatchStatus
import androidx.glance.action.actionParametersOf

/**
 * The home-screen card: what HOPA is doing, and one tap into the mic. It reads
 * the same one-line status the watch gets, so a run started on the phone is
 * visible without opening anything.
 */
class HopaWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val line = WatchStatus.label(context)
        provideContent {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(ColorProvider(Ink))
                    .cornerRadius(24.dp)
                    .padding(16.dp)
                    .clickable(actionStartActivity(open(context, "hopa://ask"), actionParametersOf())),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "HOPA",
                    style = TextStyle(
                        color = ColorProvider(Accent),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                Text(
                    text = line,
                    style = TextStyle(
                        color = ColorProvider(Cream),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    modifier = GlanceModifier.padding(top = 6.dp),
                )
                Text(
                    text = "Ask",
                    style = TextStyle(
                        color = ColorProvider(Ink),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    modifier = GlanceModifier
                        .padding(top = 10.dp)
                        .background(ColorProvider(Accent))
                        .cornerRadius(20.dp)
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .clickable(actionStartActivity(open(context, "hopa://voice"), actionParametersOf())),
                )
            }
        }
    }

    private fun open(context: Context, uri: String) = Intent(
        context,
        MainActivity::class.java,
    ).apply {
        action = Intent.ACTION_VIEW
        data = Uri.parse(uri)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private companion object {
        val Ink = Color(0xFF0B0A09)
        val Cream = Color(0xFFF4F1E9)
        val Accent = Color(0xFFFF8A4C)
    }
}
