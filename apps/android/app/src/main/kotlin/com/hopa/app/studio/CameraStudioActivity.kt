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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoCamera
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.hopa.capabilities.creative.CreativeEngine
import com.hopa.capabilities.creative.CreativeRender
import com.hopa.capabilities.creative.CreativeStyle
import com.hopa.capabilities.creative.FrameCoach
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.min
import kotlinx.coroutines.launch

/**
 * The camera studio.
 *
 * The camera is the screen: a full-bleed preview with the controls floating on
 * a sheet at the bottom, where a thumb reaches. Styles, actions and the
 * listing live in that sheet and only appear once there is something to act
 * on; on the live camera there is one control that matters, the shutter.
 */
class CameraStudioActivity : ComponentActivity() {
    private val engine by lazy { CreativeEngine(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            StudioScreen(
                render = { uri, style -> engine.renderWithCutout(uri, style) },
                compose = { cutout, style -> engine.compose(cutout, style) },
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
        lastSaved?.let { previous -> runCatching { contentResolver.delete(previous, null, null) } }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "hopa-${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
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
                    type = "image/*"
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
    render: suspend (Uri, CreativeStyle) -> Result<CreativeRender>,
    compose: suspend (File, CreativeStyle) -> Result<File>,
    stroke: suspend (File, List<Pair<Float, Float>>, Float) -> Result<File?>,
    onSave: (File) -> Boolean,
    onShare: (File) -> Unit,
    onToChat: (File) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }
    var resultPath by rememberSaveable { mutableStateOf<String?>(null) }
    var cutoutPath by rememberSaveable { mutableStateOf<String?>(null) }
    var originalCutoutPath by rememberSaveable { mutableStateOf<String?>(null) }
    var style by rememberSaveable { mutableStateOf(CreativeStyle.WHITE) }
    var session by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedNotice by remember { mutableStateOf<String?>(null) }
    var comparing by remember { mutableStateOf(false) }
    var eraseMode by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf("") }
    var lastHintAt by remember { mutableLongStateOf(0L) }
    var canvasSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var strokePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }

    val shotFile = shotPath?.let(::File)
    val result = resultPath?.let(::File)
    val shot = shotFile?.let {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it)
    }
    val shots = remember(session) { session.split('\n').filter { it.isNotBlank() } }
    val cutoutSize = remember(cutoutPath) {
        cutoutPath?.let { path ->
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth > 0) opts.outWidth to opts.outHeight else null
        }
    }
    val density = LocalDensity.current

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

    fun rememberShot(path: String) {
        session = (shots + path).takeLast(12).joinToString("\n")
    }

    fun process(uri: Uri) {
        busy = true
        error = null
        savedNotice = null
        scope.launch {
            render(uri, style)
                .onSuccess { shot0 ->
                    resultPath = shot0.render.absolutePath
                    cutoutPath = shot0.cutout.absolutePath
                    originalCutoutPath = shot0.cutout.absolutePath
                    rememberShot(shot0.render.absolutePath)
                    savedNotice = if (onSave(shot0.render)) "Saved" else null
                }
                .onFailure { error = it.message ?: "Could not clean this photo" }
            busy = false
        }
    }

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

    fun undoErase() {
        val original = originalCutoutPath?.let(::File) ?: return
        busy = true
        scope.launch {
            compose(original, style)
                .onSuccess { rendered ->
                    cutoutPath = original.absolutePath
                    resultPath = rendered.absolutePath
                    savedNotice = if (onSave(rendered)) "Saved" else null
                }
                .onFailure { error = it.message ?: "Could not undo" }
            busy = false
        }
    }

    fun mapTap(offset: Offset): Pair<Float, Float>? {
        val dims = cutoutSize ?: return null
        val pad = with(density) { 6.dp.toPx() }
        // The render fills the screen with ContentScale.Crop; map through the
        // shorter axis so a tap still lands on the right pixel.
        val side = minOf(canvasSize.width, canvasSize.height).toFloat() - 2 * pad
        if (side <= 0f) return null
        val left = (canvasSize.width - side) / 2f + pad
        val top = (canvasSize.height - side) / 2f + pad
        val fx = (offset.x - left) / side
        val fy = (offset.y - top) / side
        if (fx !in 0f..1f || fy !in 0f..1f) return null
        val (cw, ch) = dims
        val plate = maxOf(cw, ch) / 0.86f
        return ((fx * plate - (plate - cw) / 2f) / cw) to
            ((fy * plate - (plate - ch) / 2f) / ch)
    }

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
                    savedNotice = if (onSave(rendered)) "Saved" else null
                }
                .onFailure { error = it.message ?: "Could not erase that" }
            busy = false
        }
    }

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
                savedNotice = if (onSave(rendered)) "Saved" else null
            }
            .onFailure { error = it.message ?: "Could not clean this photo" }
        busy = false
    }

    val preview = result ?: shotFile
    val done = result
    // The sheet sits over the photo, so the photo stops where the sheet starts:
    // a square render must never be cropped by the page.
    var sheetHeight by remember { mutableStateOf(0) }
    val sheetInset = with(density) { sheetHeight.toDp() }

    Box(Modifier.fillMaxSize().background(Paper)) {
        // ── The camera is the screen ────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = sheetInset)
                .onSizeChanged { canvasSize = it }
                .pointerInput(eraseMode, resultPath, cutoutSize, canvasSize) {
                    if (done == null) return@pointerInput
                    if (eraseMode) {
                        detectDragGestures(
                            onDragStart = { strokePoints = listOf(it) },
                            onDrag = { change, _ -> strokePoints = strokePoints + change.position },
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
                },
        ) {
            if (preview != null && preview.exists()) {
                Crossfade(
                    targetState = done != null && !comparing,
                    animationSpec = tween(200),
                    label = "before-after",
                ) { finished ->
                    val file = if (finished) done else shotFile
                    if (file != null && file.exists()) {
                        Image(
                            bitmap = remember(file) { file.asImage() },
                            contentDescription = if (finished) "Clean shot" else "Your photo",
                            contentScale = if (finished) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            } else {
                StudioView(camera = camera, hint = hint, onHint = { text ->
                    val now = System.currentTimeMillis()
                    if (now - lastHintAt > 250) {
                        lastHintAt = now
                        hint = text
                    }
                })
            }
            if (eraseMode && strokePoints.isNotEmpty()) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    strokePoints.forEach { point ->
                        drawCircle(Accent.copy(alpha = 0.45f), 26.dp.toPx(), point)
                    }
                }
            }
        }

        // ── Floating back ──────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .padding(start = 16.dp, top = 8.dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.92f))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Ink2)
        }

        // ── The sheet ──────────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { sheetHeight = it.height }
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(Paper)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            if (done == null) {
                // Live: one hint, one shutter.
                Text(
                    text = hint.ifBlank { "One item, on a plain surface" },
                    color = if (error == null) Muted2 else Danger,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(
                        text = it,
                        color = Danger,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    // Session thumbnails carry the batch; the shutter keeps the
                    // centre of gravity.
                    Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterStart) {
                        shots.lastOrNull()?.let { path ->
                            Image(
                                bitmap = remember(path) { File(path).asImage() },
                                contentDescription = "Last shot",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(1.dp, Line2, RoundedCornerShape(14.dp))
                                    .clickable {
                                        resultPath = path
                                        shotPath = null
                                    },
                            )
                        }
                    }
                    Shutter(busy = busy, enabled = !busy) {
                        val uri = shot
                        if (uri == null) shoot() else process(uri)
                    }
                    Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .border(1.dp, Line2, CircleShape)
                                    .clickable {
                                        context.startActivity(
                                            Intent(context, ListingDraftActivity::class.java),
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("⌸", color = Ink2, fontSize = 20.sp)
                            }
                            Text(
                                text = "Sell",
                                color = Muted2,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${style.label()} · ${done.length() / 1024} KB",
                        color = Ink2,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = savedNotice ?: "Not saved",
                        color = if (savedNotice != null) Accent else Muted2,
                        fontSize = 12.sp,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CreativeStyle.entries.forEach { entry ->
                        Swatch(entry, style == entry) { style = entry }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    TextAction(if (eraseMode) "Erasing" else "Erase", eraseMode) {
                        eraseMode = !eraseMode
                    }
                    if (cutoutPath != originalCutoutPath) {
                        TextAction("Undo", false) { undoErase() }
                    }
                    TextAction("Keep shooting", false) {
                        resultPath = null
                        shotPath = null
                        savedNotice = null
                        eraseMode = false
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GhostPill("Share", Modifier.weight(1f)) { onShare(done) }
                    GhostPill("Chat", Modifier.weight(1f)) { onToChat(done) }
                    AccentPill("Sell it", Modifier.weight(1f)) {
                        context.startActivity(Intent(context, ListingDraftActivity::class.java))
                    }
                }
            }
        }
    }
}

@Composable
private fun Shutter(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(78.dp)
            .clip(CircleShape)
            .border(2.dp, if (busy) Line2 else Accent, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(
                color = Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(26.dp),
            )
        } else {
            Box(
                Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(Accent),
            )
        }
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
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Box(Modifier.fillMaxSize().background(Paper), contentAlignment = Alignment.Center) {
                Text("The studio needs the camera", color = Muted2, fontSize = 13.sp)
            }
        }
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
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = onDone(true)
                override fun onError(exception: ImageCaptureException) = onDone(false)
            },
        )
    }

    fun release() {
        runCatching { provider?.unbindAll() }
        executor.shutdown()
    }
}

@Composable
private fun Swatch(style: CreativeStyle, selected: Boolean, onClick: () -> Unit) {
    val border by animateFloatAsState(if (selected) 2f else 1f, label = "swatch")
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .then(
                    if (style == CreativeStyle.GRADIENT) {
                        Modifier.background(
                            Brush.verticalGradient(listOf(Color(0xFFFBFAF8), Color(0xFFE0DED8))),
                        )
                    } else {
                        Modifier.background(style.previewColor())
                    },
                )
                .border(border.dp, if (selected) Accent else Line2, RoundedCornerShape(14.dp))
                .clickable(onClick = onClick),
        ) {
            if (style == CreativeStyle.CLEAR) {
                Text(
                    text = "PNG",
                    color = Muted2,
                    fontSize = 9.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        Text(
            text = style.label(),
            color = if (selected) Accent else Muted2,
            fontSize = 10.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun TextAction(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (active) Accent else Ink2,
        fontSize = 13.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun GhostPill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(23.dp))
            .background(Color.White)
            .border(1.dp, Line2, RoundedCornerShape(23.dp))
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Ink2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun AccentPill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(23.dp))
            .background(Accent)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.PhotoCamera,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 6.dp),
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

private fun File.asImage() =
    android.graphics.BitmapFactory.decodeFile(absolutePath).asImageBitmap()

private val Paper = Color(0xFFFBFAF7)
private val Ink2 = Color(0xFF1A1815)
private val Line2 = Color(0xFFE2DED4)
private val Muted2 = Color(0xFF6B645B)
private val Accent = Color(0xFFFF8A4C)
private val Danger = Color(0xFFB3261E)
