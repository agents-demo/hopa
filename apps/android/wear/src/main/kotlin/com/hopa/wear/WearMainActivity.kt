package com.hopa.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The watch surface. The halo around the mascot is the agent's state: calm when
 * idle, a live waveform while listening, turning while working, amber when the
 * phone needs the person, full when done.
 */
class WearMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                WatchScreen(
                    startVoice = intent?.data?.host == "voice" ||
                        intent?.getStringExtra("hopa.voice") == "1",
                )
            }
        }
    }
}

private enum class Screen { IDLE, LISTENING, WORKING, NEEDS, DONE }

@Composable
private fun WatchScreen(startVoice: Boolean = false) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var screen by remember { mutableStateOf(Screen.IDLE) }
    var line by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf("") }
    var since by remember { mutableLongStateOf(0L) }
    var doneSeconds by remember { mutableLongStateOf(0L) }
    var transcript by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val speech = remember {
        WatchSpeech(
            context = context,
            onPartial = { transcript = it },
            onFinal = { text ->
                transcript = text
                WearWire.send(context, "${WearWire.SAY}|$text")
                // The reading follows the turn, not the other way round: the
                // phone sees the words first and the beat lands a few seconds
                // later.
                scope.launch {
                    WatchVitals.heartRate(context)?.let { bpm ->
                        WearWire.send(context, "${WearWire.BEAT}|$bpm")
                    }
                }
                screen = Screen.IDLE
                notice = "Sent to the phone"
            },
            onError = { message ->
                screen = Screen.IDLE
                notice = message
            },
        )
    }
    DisposableEffect(Unit) {
        onDispose { speech.stop() }
    }

    fun applyStatus(status: WearWire.Status) {
        when (status.state) {
            WearWire.WORKING -> {
                line = status.line
                detail = status.detail
                since = status.startedAt
                screen = Screen.WORKING
            }

            WearWire.NEEDS -> {
                line = status.line.ifBlank { "Needs your OK" }
                detail = status.detail
                screen = Screen.NEEDS
            }

            WearWire.IDLE -> {
                // A run that ends while we were watching it deserves a short
                // receipt, not a snap back to the idle card.
                if (screen == Screen.WORKING) {
                    doneSeconds = ((System.currentTimeMillis() - since) / 1000L).coerceAtLeast(0L)
                    screen = Screen.DONE
                } else if (screen == Screen.DONE) {
                    // The answer usually lands a moment after the run stops;
                    // keep the receipt up and fill in the line.
                    if (status.line.isNotBlank()) line = status.line
                } else if (screen != Screen.LISTENING) {
                    screen = Screen.IDLE
                    line = status.line
                }
            }
        }
    }

    DisposableEffect(Unit) {
        val listener = WearWire.listen(context) { status -> applyStatus(status) }
        onDispose { WearWire.stopListening(context, listener) }
    }

    // The cached copy opens instantly, and the service keeps pushing while the
    // screen is off.
    LaunchedEffect(Unit) {
        WatchCache.load(context)?.let { applyStatus(WearWire.parse(it)) }
        WatchCache.payload.collect { raw -> if (raw != null) applyStatus(WearWire.parse(raw)) }
    }

    // Catch up on what the phone already sent: messages are not queued for a
    // listener that was not there.
    LaunchedEffect(Unit) {
        delay(500)
        WearWire.send(context, WearWire.STATUS)
    }

    LaunchedEffect(screen, doneSeconds) {
        if (screen == Screen.DONE) {
            delay(8_000)
            if (screen == Screen.DONE) screen = Screen.IDLE
        }
    }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2_800)
            notice = null
        }
    }

    fun beginListening() {
        if (!speech.available) {
            notice = "Voice isn't set up on this watch"
            return
        }
        transcript = ""
        notice = null
        screen = Screen.LISTENING
        speech.start()
    }

    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) beginListening() else notice = "Microphone is off"
    }

    val bodyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* a refusal only costs the context line */ }

    fun ask() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) beginListening() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
        // Asked once, never blocking: a refused heart-rate permission just
        // means the phone gets no context line.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BODY_SENSORS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { bodyPermission.launch(Manifest.permission.BODY_SENSORS) }
        }
    }

    fun tap(action: () -> Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        action()
    }

    // The tile's Ask button lands here with `hopa://voice`.
    LaunchedEffect(Unit) {
        if (startVoice) {
            delay(250)
            ask()
        }
    }

    AppScaffold(
        timeText = { TimeText() },
        containerColor = WearColor.Background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (screen) {
                Screen.LISTENING -> Listening(
                    transcript = transcript,
                    onCancel = {
                        speech.stop()
                        transcript = ""
                        screen = Screen.IDLE
                    },
                )

                Screen.WORKING -> Working(
                    line = line,
                    since = since,
                    onStop = { tap { WearWire.send(context, WearWire.STOP) } },
                    onOpen = { tap { WearWire.send(context, WearWire.OPEN) } },
                )

                Screen.NEEDS -> Needs(
                    line = line,
                    detail = detail,
                    onOpen = { tap { WearWire.send(context, WearWire.OPEN) } },
                )

                Screen.DONE -> Done(
                    seconds = doneSeconds,
                    line = line,
                    onAgain = { tap { ask() } },
                    onOpen = { tap { WearWire.send(context, WearWire.OPEN) } },
                )

                Screen.IDLE -> Idle(
                    notice = notice ?: line,
                    onAsk = { tap { ask() } },
                    onOpen = { tap { WearWire.send(context, WearWire.OPEN) } },
                )
            }
        }
    }
}

@Composable
private fun Idle(notice: String, onAsk: () -> Unit, onOpen: () -> Unit) {
    Halo(Screen.IDLE, Modifier.size(68.dp)) {
        Mascot(36.dp)
    }
    Text(
        text = "HOPA",
        color = WearColor.Accent,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 2.5.sp,
        modifier = Modifier.padding(top = 7.dp),
    )
    StatusCard(text = notice.ifBlank { stringResource(R.string.wear_ready) })
    Row(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Pill(
            label = stringResource(R.string.wear_ask),
            filled = true,
            modifier = Modifier.weight(1f),
            leading = { MicGlyph() },
            onClick = onAsk,
        )
        RoundButton(onClick = onOpen) { PhoneGlyph() }
    }
}

@Composable
private fun Listening(transcript: String, onCancel: () -> Unit) {
    Halo(Screen.LISTENING, Modifier.size(68.dp)) {
        Waveform()
    }
    Text(
        text = transcript.ifBlank { stringResource(R.string.wear_listening) },
        color = if (transcript.isBlank()) WearColor.Muted else WearColor.Text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        lineHeight = 17.sp,
        maxLines = 3,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, start = 6.dp, end = 6.dp),
    )
    Text(
        text = stringResource(R.string.wear_listen_hint),
        color = WearColor.Muted,
        fontSize = 10.sp,
        modifier = Modifier.padding(top = 3.dp),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth(0.72f)
            .padding(top = 8.dp)
            .height(38.dp)
            .background(WearColor.Card, RoundedCornerShape(19.dp))
            .border(1.dp, WearColor.Line, RoundedCornerShape(19.dp))
            .clickable(onClick = onCancel),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.wear_cancel), color = WearColor.Text, fontSize = 12.sp)
    }
}

@Composable
private fun Working(line: String, since: Long, onStop: () -> Unit, onOpen: () -> Unit) {
    val rotation = rememberInfiniteTransition(label = "halo").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spin",
    ).value
    val now by produceState(System.currentTimeMillis(), since) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    Halo(Screen.WORKING, Modifier.size(68.dp), rotation = rotation) {
        Mascot(36.dp)
    }
    Text(
        text = line.ifBlank { stringResource(R.string.wear_working) },
        color = WearColor.Text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        lineHeight = 16.sp,
        maxLines = 2,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .padding(top = 8.dp),
    )
    Text(
        text = "${WatchFormat.elapsed(since, now)} · on phone",
        color = WearColor.Muted,
        fontSize = 11.sp,
        modifier = Modifier.padding(top = 3.dp),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Pill(
            label = stringResource(R.string.wear_stop),
            filled = false,
            modifier = Modifier.weight(1f),
            onClick = onStop,
        )
        RoundButton(onClick = onOpen) { PhoneGlyph() }
    }
}

@Composable
private fun Needs(line: String, detail: String, onOpen: () -> Unit) {
    Halo(Screen.NEEDS, Modifier.size(68.dp)) {
        Mascot(36.dp)
        Box(
            modifier = Modifier
                .size(17.dp)
                .align(Alignment.BottomEnd)
                .offset(x = 1.dp, y = (-1).dp)
                .background(WearColor.Amber, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("!", color = WearColor.Ink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
    Text(
        text = line,
        color = WearColor.Text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        lineHeight = 16.sp,
        maxLines = 2,
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .padding(top = 8.dp),
    )
    if (detail.isNotBlank()) {
        Text(
            text = detail,
            color = WearColor.Muted,
            fontSize = 10.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, start = 8.dp, end = 8.dp),
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .height(38.dp)
            .background(WearColor.Amber, RoundedCornerShape(19.dp))
            .clickable(onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.wear_open_phone),
            color = WearColor.Ink,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun Done(seconds: Long, line: String, onAgain: () -> Unit, onOpen: () -> Unit) {
    Halo(Screen.DONE, Modifier.size(68.dp)) {
        Mascot(36.dp)
        Box(
            modifier = Modifier
                .size(17.dp)
                .align(Alignment.BottomEnd)
                .offset(x = 1.dp, y = (-1).dp)
                .background(WearColor.Accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("✓", color = WearColor.Ink, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
    }
    Text(
        text = stringResource(R.string.wear_done, seconds.toString()),
        color = WearColor.Text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 8.dp),
    )
    Text(
        text = line.ifBlank { stringResource(R.string.wear_done_hint) },
        color = WearColor.Muted,
        fontSize = 10.sp,
        textAlign = TextAlign.Center,
        lineHeight = 13.sp,
        maxLines = 2,
        modifier = Modifier.padding(top = 2.dp),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Pill(
            label = stringResource(R.string.wear_again),
            filled = true,
            modifier = Modifier.weight(1f),
            onClick = onAgain,
        )
        RoundButton(onClick = onOpen) { PhoneGlyph() }
    }
}

/** The halo, and whatever sits inside it. */
@Composable
private fun Halo(
    screen: Screen,
    modifier: Modifier = Modifier,
    rotation: Float = 0f,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.5.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = WearColor.Line,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke),
            )
            val accent = when (screen) {
                Screen.NEEDS -> WearColor.Amber
                Screen.IDLE -> WearColor.Accent.copy(alpha = 0.45f)
                else -> WearColor.Accent
            }
            val (start, sweep) = when (screen) {
                Screen.WORKING -> (-90f + rotation) to 90f
                Screen.NEEDS -> -90f to 300f
                else -> -90f to 360f
            }
            drawArc(
                color = accent,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        content()
    }
}

@Composable
private fun Mascot(size: androidx.compose.ui.unit.Dp) {
    Image(
        painter = painterResource(R.drawable.hopa_mascot),
        contentDescription = null,
        modifier = Modifier.size(size),
    )
}

@Composable
private fun Waveform() {
    val transition = rememberInfiniteTransition(label = "wave")
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(6) { index ->
            val scale by transition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = 380 + index * 90,
                        easing = LinearEasing,
                    ),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "bar$index",
            )
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height((34f * scale).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(WearColor.Accent),
            )
        }
    }
}

@Composable
private fun StatusCard(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 7.dp)
            .height(32.dp)
            .background(WearColor.Card, RoundedCornerShape(17.dp))
            .border(1.dp, WearColor.Line, RoundedCornerShape(17.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = WearColor.Text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun Pill(
    label: String,
    filled: Boolean,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(38.dp)
            .background(
                if (filled) WearColor.Accent else WearColor.Card,
                RoundedCornerShape(19.dp),
            )
            .border(
                if (filled) 0.dp else 1.dp,
                WearColor.Line,
                RoundedCornerShape(19.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            leading?.invoke()
            Text(
                text = label,
                color = if (filled) WearColor.Ink else WearColor.Text,
                fontSize = 12.sp,
                fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RoundButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .background(WearColor.Card, CircleShape)
            .border(1.dp, WearColor.Line, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** A phone outline: a small device with its speaker dot. */
@Composable
private fun PhoneGlyph() {
    Canvas(Modifier.size(14.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.5.dp.toPx()
        drawRoundRect(
            color = WearColor.Muted,
            topLeft = Offset(w * 0.30f, h * 0.06f),
            size = Size(w * 0.40f, h * 0.88f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.10f),
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = WearColor.Muted,
            radius = w * 0.045f,
            center = Offset(w * 0.50f, h * 0.80f),
        )
    }
}

/** A microphone, so "Ask" reads as talk, not type. */
@Composable
private fun MicGlyph() {
    Canvas(Modifier.size(11.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.5.dp.toPx()
        drawRoundRect(
            color = WearColor.Ink,
            topLeft = Offset(w * 0.33f, 0f),
            size = Size(w * 0.34f, h * 0.54f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.17f),
        )
        drawArc(
            color = WearColor.Ink,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.16f, h * 0.28f),
            size = Size(w * 0.68f, h * 0.42f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = WearColor.Ink,
            start = Offset(w * 0.50f, h * 0.70f),
            end = Offset(w * 0.50f, h * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** The watch palette: HOPA's ink and accent, tuned for a dark round screen. */
private object WearColor {
    val Background = Color(0xFF0B0A09)
    val Card = Color(0xFF191714)
    val Line = Color(0xFF2A2723)
    val Text = Color(0xFFF4F1E9)
    val Muted = Color(0xFF9B958B)
    val Accent = Color(0xFFFF8A4C)
    val Amber = Color(0xFFF2B84B)

    /** Text on the accent or amber fill. */
    val Ink = Color(0xFF201006)
}
