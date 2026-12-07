package com.hopa.wear

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import kotlinx.coroutines.delay

/**
 * The watch surface: one status card, the mascot, and one row of actions.
 * Everything fits above the curve of a round screen without scrolling.
 */
class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                WatchScreen()
            }
        }
    }
}

@Composable
private fun WatchScreen() {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var busy by remember { mutableStateOf(false) }
    var since by remember { mutableLongStateOf(0L) }
    var status by remember { mutableStateOf(context.getString(R.string.wear_waiting)) }
    var pulse by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        val listener = WearWire.listen(context) { working, startedAt, text ->
            busy = working
            since = startedAt
            status = when {
                text.isNotBlank() -> text
                working -> context.getString(R.string.wear_working)
                else -> context.getString(R.string.wear_idle)
            }
        }
        onDispose { WearWire.stopListening(context, listener) }
    }

    // Catch up on what the phone already sent: messages are not queued for a
    // listener that was not there.
    LaunchedEffect(Unit) {
        delay(600)
        WearWire.send(context, WearWire.STATUS)
    }

    // The phone sends when the run started, so the watch can count without a
    // message every second.
    val now by produceState(System.currentTimeMillis(), busy, since) {
        while (busy) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    LaunchedEffect(busy) {
        while (busy) {
            pulse = !pulse
            delay(900)
        }
        pulse = true
    }

    fun tap(action: () -> Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        action()
    }

    AppScaffold(
        timeText = { TimeText() },
        containerColor = WearColor.Background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.hopa_mascot),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "HOPA",
                    color = WearColor.Accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp,
                )
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .alpha(if (busy && pulse) 1f else if (busy) 0.2f else 0f)
                        .background(WearColor.Accent, CircleShape),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .background(WearColor.Card, RoundedCornerShape(20.dp))
                    .border(1.dp, WearColor.Line, RoundedCornerShape(20.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = status,
                    color = WearColor.Text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    lineHeight = 15.sp,
                    maxLines = 3,
                )
                if (busy) {
                    Text(
                        text = elapsed(since, now),
                        color = WearColor.Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (busy) {
                    Pill(
                        label = stringResource(R.string.wear_stop),
                        filled = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            tap {
                                WearWire.send(context, WearWire.STOP)
                                busy = false
                                since = 0L
                                status = context.getString(R.string.wear_idle)
                            }
                        },
                    )
                } else {
                    Pill(
                        label = stringResource(R.string.wear_ask),
                        filled = true,
                        modifier = Modifier.weight(1.3f),
                        onClick = { tap { WearWire.send(context, WearWire.ASK) } },
                    )
                }
                Pill(
                    label = stringResource(R.string.wear_open),
                    filled = false,
                    modifier = Modifier.weight(1f),
                    onClick = { tap { WearWire.send(context, WearWire.OPEN) } },
                )
            }
        }
    }
}

/** A pill: filled for the one action that matters, quiet otherwise. */
@Composable
private fun Pill(
    label: String,
    filled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(40.dp)
            .background(
                if (filled) WearColor.Accent else WearColor.Card,
                RoundedCornerShape(20.dp),
            )
            .border(
                if (filled) 0.dp else 1.dp,
                WearColor.Line,
                RoundedCornerShape(20.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (filled) WearColor.Ink else WearColor.Text,
            fontSize = 12.sp,
            fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private fun elapsed(since: Long, now: Long): String {
    if (since <= 0L) return ""
    val seconds = ((now - since).coerceAtLeast(0L) / 1000L).toInt()
    val minutes = seconds / 60
    return "%d:%02d".format(minutes, seconds % 60)
}

/** The watch palette: HOPA's ink and accent, tuned for a dark round screen. */
private object WearColor {
    val Background = Color(0xFF0B0A09)
    val Card = Color(0xFF1A1815)
    val Line = Color(0xFF2A2723)
    val Text = Color(0xFFF4F1E9)
    val Muted = Color(0xFF9B958B)
    val Accent = Color(0xFFFF8A4C)

    /** Text on the accent fill. */
    val Ink = Color(0xFF201006)
}
