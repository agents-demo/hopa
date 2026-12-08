package com.hopa.app.studio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.hopa.app.R
import com.hopa.capabilities.creative.CreativeEngine
import com.hopa.capabilities.creative.CreativeStyle
import com.hopa.capabilities.creative.FrameCoach
import com.hopa.capabilities.creative.IntRect
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.min
import kotlinx.coroutines.launch

/**
 * The camera studio: one object in, one clean square shot out.
 *
 * The camera lives inside this screen — no trip through the system camera and
 * no "Retry / OK" — so a shot is one tap, the render starts by itself, and a
 * style change re-renders from the same original.
 */
class CameraStudioActivity : ComponentActivity() {
    private val engine by lazy { CreativeEngine(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            StudioScreen(
                render = { uri, style -> engine.renderWithCutout(uri, style) },
                compose = { cutout, style -> engine.compose(cutout, style) },
                erase = { cutout, x, y -> engine.eraseBlob(cutout, x, y) },
                stroke = { cutout, points, radius -> engine.eraseStroke(cutout, points, radius) },
                onSave = { file -> save(file) },
                onShare = { file -> share(file) },
                onToChat = { file -> toChat(file) },
                onClose = { finish() },
            )
        }
    }

    private var lastSaved: Uri? = null

    /** Writes the render into Pictures/HOPA so the gallery sees it at once. */
    private fun save(file: File): Boolean {
        // One entry per shot: a style change replaces the previous render
        // instead of filling the gallery with every attempt.
        lastSaved?.let { previous -> runCatching { contentResolver.delete(previous, null, null) } }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "hopa-${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HOPA")
            }
        }
        val target = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        val ok = runCatching {
            contentResolver.openOutputStream(target)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } != null
        }.getOrDefault(false)
        if (ok) lastSaved = target
        return ok
    }

    private fun share(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                "Share the shot",
            ),
        )
    }

    /** Hands the render back to the chat that opened the studio. */
    private fun toChat(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        setResult(RESULT_OK, Intent().setData(uri))
        finish()
    }
}

@Composable
private fun StudioScreen(
    render: suspend (Uri, CreativeStyle) -> Result<com.hopa.capabilities.creative.CreativeRender>,
    compose: suspend (File, CreativeStyle) -> Result<File>,
    erase: suspend (File, Float, Float) -> Result<File?>,
    stroke: suspend (File, List<Pair<Float, Float>>, Float) -> Result<File?>,
    onSave: (File) -> Boolean,
    onShare: (File) -> Unit,
    onToChat: (File) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Paths, not Files: a rotation must not throw the shot away.
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }
    var resultPath by rememberSaveable { mutableStateOf<String?>(null) }
    var cutoutPath by rememberSaveable { mutableStateOf<String?>(null) }
    var originalCutoutPath by rememberSaveable { mutableStateOf<String?>(null) }
    var style by rememberSaveable { mutableStateOf(CreativeStyle.WHITE) }
    var eraseMode by remember { mutableStateOf(false) }
    var strokePoints by remember { mutableStateOf<List<androidx.compose.ui.geometry.Offset>>(emptyList()) }
    var canvasSide by remember { mutableStateOf(0f) }
    var canvasLeft by remember { mutableStateOf(0f) }
    var canvasTop by remember { mutableStateOf(0f) }
    // The session: every render of this visit, newest last, as a newline list
    // so a rotation keeps the strip.
    var session by rememberSaveable { mutableStateOf("") }
    val shots = remember(session) { session.split('\n').filter { it.isNotBlank() } }
    fun rememberShot(path: String) {
        session = (shots + path).takeLast(12).joinToString("\n")
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedNotice by remember { mutableStateOf<String?>(null) }
    var comparing by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }
    var lastHintAt by remember { mutableLongStateOf(0L) }

    val shotFile = shotPath?.let { File(it) }
    val result = resultPath?.let { File(it) }
    val shot = shotFile?.let {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it)
    }

    val camera = remember { StudioCamera(context) }
    DisposableEffect(Unit) { onDispose { camera.release() } }

    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (!granted) error = "Camera permission is off" }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(android.Manifest.permission.CAMERA)
        }
    }

    val cutoutSize = remember(cutoutPath) {
        cutoutPath?.let { path ->
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth > 0) opts.outWidth to opts.outHeight else null
        }
    }
    val density = LocalDensity.current
    var canvasSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }

    fun mapTap(offset: Offset): Pair<Float, Float>? {
        val dims = cutoutSize ?: return null
        val pad = with(density) { 6.dp.toPx() }
        val side = minOf(canvasSize.width, canvasSize.height) - 2 * pad
        if (side <= 0f) return null
        val left = (canvasSize.width - side) / 2f + pad
        val top = (canvasSize.height - side) / 2f + pad
        val fx = (offset.x - left) / side
        val fy = (offset.y - top) / side
        if (fx !in 0f..1f || fy !in 0f..1f) return null
        val (cw, ch) = dims
        val plate = maxOf(cw, ch) / 0.86f
        val cutX = (fx * plate - (plate - cw) / 2f) / cw
        val cutY = (fy * plate - (plate - ch) / 2f) / ch
        return cutX to cutY
    }

    fun process(uri: Uri) {
        busy = true
        error = null
        savedNotice = null
        scope.launch {
            render(uri, style)
                .onSuccess { shot ->
                    resultPath = shot.render.absolutePath
                    cutoutPath = shot.cutout.absolutePath
                    originalCutoutPath = shot.cutout.absolutePath
                    rememberShot(shot.render.absolutePath)
                    savedNotice = if (onSave(shot.render)) "Saved to Pictures/HOPA" else null
                }
                .onFailure { error = it.message ?: "Could not clean this photo" }
            busy = false
        }
    }

    /** Brings the whole cut-out back after a few taps. */
    fun undoErase() {
        val original = originalCutoutPath?.let(::File) ?: return
        busy = true
        scope.launch {
            compose(original, style)
                .onSuccess { rendered ->
                    cutoutPath = original.absolutePath
                    resultPath = rendered.absolutePath
                    savedNotice = if (onSave(rendered)) "Saved to Pictures/HOPA" else null
                }
                .onFailure { error = it.message ?: "Could not undo" }
            busy = false
        }
    }

    /** End of a drag: the stroke becomes part of the cut-out. */
    fun strokeDone() {
        val cutout = cutoutPath?.let(::File) ?: return
        val fractions = strokePoints.mapNotNull { mapTap(it) }
        strokePoints = emptyList()
        if (fractions.isEmpty() || busy) return
        busy = true
        scope.launch {
            val erased = stroke(cutout, fractions, 0.035f).getOrNull()
            if (erased == null) {
                busy = false
                return@launch
            }
            cutoutPath = erased.absolutePath
            compose(erased, style)
                .onSuccess { rendered ->
                    resultPath = rendered.absolutePath
                    savedNotice = if (onSave(rendered)) "Saved to Pictures/HOPA" else null
                }
                .onFailure { error = it.message ?: "Could not erase that" }
            busy = false
        }
    }

    fun eraseAt(fractionX: Float, fractionY: Float) {
        val cutout = cutoutPath?.let(::File) ?: return
        if (busy) return
        busy = true
        scope.launch {
            val erased = erase(cutout, fractionX, fractionY).getOrNull()
            if (erased == null) {
                busy = false
                return@launch
            }
            cutoutPath = erased.absolutePath
            compose(erased, style)
                .onSuccess { rendered ->
                    resultPath = rendered.absolutePath
                    savedNotice = if (onSave(rendered)) "Saved to Pictures/HOPA" else null
                }
                .onFailure { error = it.message ?: "Could not remove that" }
            busy = false
        }
    }

    /** One shot: file first, then the render starts on its own. */
    fun shoot() {
        val dir = File(context.cacheDir, "studio").apply { mkdirs() }
        val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
        shotPath = file.absolutePath
        error = null
        savedNotice = null
        camera.capture(file) { ok ->
            if (!ok) {
                error = "Could not take the photo"
                return@capture
            }
            process(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
        }
    }

    /** Changing the style on a finished shot re-composes the same cut-out. */
    LaunchedEffect(style) {
        val uri = shot ?: return@LaunchedEffect
        if (result == null && !busy) return@LaunchedEffect
        busy = true
        error = null
        val cutout = cutoutPath?.let(::File)
        val outcome = if (cutout != null && cutout.exists()) {
            compose(cutout, style)
        } else {
            render(uri, style).map { it.render }
        }
        outcome
            .onSuccess { rendered ->
                resultPath = rendered.absolutePath
                savedNotice = if (onSave(rendered)) "Saved to Pictures/HOPA" else null
            }
            .onFailure { error = it.message ?: "Could not clean this photo" }
        busy = false
    }

    val preview = result ?: shotFile
    val done = result

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .systemBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleButton(onClick = onClose) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Cream)
            }
            Text(
                text = "Camera studio",
                color = Cream,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "Listing",
                color = Muted,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        context.startActivity(
                            android.content.Intent(context, ListingDraftActivity::class.java),
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            if (preview != null) {
                CircleButton(
                    onClick = {
                        resultPath = null
                        shotPath = null
                        error = null
                        savedNotice = null
                    },
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Retake", tint = Muted)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(28.dp))
                .background(Card)
                .border(1.dp, Line, RoundedCornerShape(28.dp))
                .pointerInput(eraseMode, resultPath, cutoutSize, canvasSize) {
                    if (result == null) return@pointerInput
                    if (eraseMode) {
                        detectDragGestures(
                            onDragStart = { strokePoints = listOf(it) },
                            onDrag = { change, _ ->
                                strokePoints = strokePoints + change.position
                            },
                            onDragEnd = { strokeDone() },
                            onDragCancel = { strokePoints = emptyList() },
                        )
                    } else {
                        detectTapGestures(
                            onPress = {
                                comparing = true
                                tryAwaitRelease()
                                comparing = false
                            },
                        )
                    }
                }
                .onSizeChanged { canvasSize = it },
            contentAlignment = Alignment.Center,
        ) {
            when {
                preview != null && preview.exists() -> Crossfade(                    targetState = done != null && !comparing,
                    animationSpec = tween(200),
                    label = "before-after",
                ) { finished ->
                    val file = if (finished) done else shotFile
                    if (file != null && file.exists()) {
                        Image(
                            bitmap = remember(file) { file.asImage() },
                            contentDescription = if (finished) "Clean shot" else "Your photo",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp),
                        )
                    }
                }
                else -> StudioView(
                    camera = camera,
                    onHint = { text ->
                        val now = System.currentTimeMillis()
                        if (now - lastHintAt > 250) {
                            lastHintAt = now
                            hint = text
                        }
                    },
                    hint = hint,
                )
            }
            if (busy) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Ink.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Busy("Cleaning up")
                }
            }
            if (done != null && !comparing) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Ink.copy(alpha = 0.55f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = if (eraseMode) "Draw over what to remove" else "Hold to compare",
                        color = Cream.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                    )
                }
            }
            if (eraseMode && strokePoints.isNotEmpty()) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    strokePoints.forEach { point ->
                        drawCircle(
                            color = Accent.copy(alpha = 0.45f),
                            radius = 22.dp.toPx(),
                            center = point,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = when {
                    done != null -> "${style.label()} · ${done.length() / 1024} KB"
                    shotPath != null && error != null -> "Could not clean this one"
                    shotPath != null -> "Cleaning up"
                    else -> hint.ifBlank { "One object, one photo" }
                },
                color = if (error == null) Muted else Color(0xFFFF8A80),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            Text("On this phone", color = Muted.copy(alpha = 0.7f), fontSize = 11.sp)
        }
        error?.let {
            Text(
                text = it,
                color = Color(0xFFFF8A80),
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        savedNotice?.let {
            Text(
                text = it,
                color = Accent,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        if (done != null && cutoutPath != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Chip(
                    label = if (eraseMode) "Draw to erase" else "Erase",
                    selected = eraseMode,
                ) { eraseMode = !eraseMode }
                if (cutoutPath != originalCutoutPath) {
                    Chip(label = "Undo", selected = false) { undoErase() }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CreativeStyle.entries.forEach { entry ->
                Swatch(
                    style = entry,
                    selected = style == entry,
                    onClick = { style = entry },
                )
            }
        }

        if (shots.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${shots.size} in this session",
                    color = Muted.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(end = 4.dp),
                )
                shots.forEach { path ->
                    Image(
                        bitmap = remember(path) { File(path).asImage() },
                        contentDescription = "Session shot",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, Line, RoundedCornerShape(14.dp))
                            .clickable {
                                resultPath = path
                                shotPath = null
                                savedNotice = null
                            },
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        if (done != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostPill(
                    text = "Keep shooting",
                    icon = Icons.Default.PhotoCamera,
                    modifier = Modifier.weight(1f),
                ) {
                    resultPath = null
                    shotPath = null
                    savedNotice = null
                }
                GhostPill(
                    text = "Share",
                    icon = Icons.Default.Share,
                    modifier = Modifier.weight(1f),
                ) { onShare(done) }
            }
            Spacer(Modifier.height(10.dp))
            PrimaryPill(
                text = "Use in chat",
                enabled = true,
                icon = null,
                modifier = Modifier.fillMaxWidth(),
            ) { onToChat(done) }
        } else {
            // The shutter: one tap, no confirmation screen.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(29.dp))
                    .background(if (busy) Card else Accent)
                    .clickable(enabled = !busy, onClick = {
                        val uri = shot
                        if (uri == null) shoot() else process(uri)
                    }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when {
                        busy -> "Working…"
                        shotPath == null -> "Take the shot"
                        else -> "Try again"
                    },
                    color = if (busy) Muted else Ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

/** Preview + analysis, one instance per screen. */
private class StudioCamera(private val context: Context) {
    private var provider: ProcessCameraProvider? = null
    private var capture: ImageCapture? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    fun bind(
        previewView: PreviewView,
        owner: androidx.lifecycle.LifecycleOwner,
        onFrame: (IntArray, Int, Int) -> Unit,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val cameraProvider = runCatching { future.get() }.getOrNull() ?: return@addListener
            provider = cameraProvider
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }
            val imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .build()
            capture = imageCapture
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build(),
                )
                .build()
            analysis.setAnalyzer(executor) { image ->
                runCatching {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val rowStride = plane.rowStride
                    val step = 8
                    val cols = (image.width / step).coerceAtLeast(2)
                    val rows = (image.height / step).coerceAtLeast(2)
                    val luma = IntArray(cols * rows)
                    val row = ByteArray(rowStride)
                    for (y in 0 until rows) {
                        val offset = y * step * rowStride
                        if (offset >= buffer.limit()) break
                        buffer.position(offset)
                        val take = min(rowStride, buffer.remaining())
                        buffer.get(row, 0, take)
                        for (x in 0 until cols) {
                            luma[y * cols + x] = row[x * step].toInt() and 0xFF
                        }
                    }
                    onFrame(luma, cols, rows)
                }
                image.close()
            }
            runCatching {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    owner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageCapture,
                    analysis,
                )
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun capture(file: File, onDone: (Boolean) -> Unit) {
        val imageCapture = capture ?: run {
            onDone(false)
            return
        }
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        imageCapture.takePicture(
            options,
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    onDone(true)
                }

                override fun onError(exception: ImageCaptureException) {
                    onDone(false)
                }
            },
        )
    }

    fun release() {
        runCatching { provider?.unbindAll() }
        executor.shutdown()
    }
}

@Composable
private fun StudioView(
    camera: StudioCamera,
    hint: String,
    onHint: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var bound by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                }
            },
            update = { view ->
                if (!bound) {
                    bound = true
                    camera.bind(view, lifecycleOwner) { luma, width, height ->
                        val score = FrameCoach.analyze(
                            luma,
                            width,
                            height,
                            FrameCoach.subjectBox(luma, width, height),
                        )
                        val text = FrameCoach.text(FrameCoach.hint(score))
                        view.post { onHint(text) }
                    }
                }
            },
        )
        if (hint.isNotBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Ink.copy(alpha = 0.6f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(text = hint, color = Cream, fontSize = 12.sp)
            }
        }
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Ink),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "The studio needs the camera",
                    color = Muted,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun Busy(label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(
            color = Accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = label,
            color = Muted,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun Swatch(style: CreativeStyle, selected: Boolean, onClick: () -> Unit) {
    val border by animateFloatAsState(if (selected) 2f else 1f, label = "swatch-border")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .then(
                    if (style == CreativeStyle.GRADIENT) {
                        Modifier.background(
                            Brush.verticalGradient(listOf(Color(0xFFFBFAF8), Color(0xFFE0DED8))),
                        )
                    } else {
                        Modifier.background(style.previewColor())
                    },
                )
                .border(
                    width = border.dp,
                    color = if (selected) Accent else Line,
                    shape = RoundedCornerShape(18.dp),
                )
                .clickable(onClick = onClick),
        ) {
            if (style == CreativeStyle.CLEAR) {
                Text(
                    text = "PNG",
                    color = Muted,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        Text(
            text = style.label(),
            color = if (selected) Accent else Muted,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

private fun CreativeStyle.previewColor(): Color = when (this) {
    CreativeStyle.WHITE -> Color.White
    CreativeStyle.PAPER -> Color(0xFFF7F1E6)
    CreativeStyle.GRADIENT -> Color.Transparent
    CreativeStyle.CLEAR -> Color(0xFF24211D)
}

private fun CreativeStyle.label(): String = when (this) {
    CreativeStyle.WHITE -> "White"
    CreativeStyle.PAPER -> "Paper"
    CreativeStyle.GRADIENT -> "Gradient"
    CreativeStyle.CLEAR -> "Clear"
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) Accent.copy(alpha = 0.18f) else Card)
            .border(1.dp, if (selected) Accent else Line, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(label, color = if (selected) Accent else Cream, fontSize = 12.sp)
    }
}

@Composable
private fun CircleButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Card)
            .border(1.dp, Line, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PrimaryPill(
    text: String,
    enabled: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(27.dp))
            .background(if (enabled) Accent else Card)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(
                it,
                contentDescription = null,
                tint = if (enabled) Color.White else Muted,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = text,
            color = if (enabled) Color.White else Muted,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = if (icon != null) 8.dp else 0.dp),
        )
    }
}

@Composable
private fun GhostPill(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(27.dp))
            .background(Card)
            .border(1.dp, Line, RoundedCornerShape(27.dp))
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Cream, modifier = Modifier.size(18.dp))
        Text(
            text = text,
            color = Cream,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

private fun File.asImage() =
    android.graphics.BitmapFactory.decodeFile(absolutePath).asImageBitmap()

private val Ink = Color(0xFFFBFAF7)
private val Card = Color(0xFFFFFFFF)
private val Line = Color(0xFFE2DED4)
private val Cream = Color(0xFF1A1815)
private val Muted = Color(0xFF6B645B)
private val Accent = Color(0xFFFF8A4C)
