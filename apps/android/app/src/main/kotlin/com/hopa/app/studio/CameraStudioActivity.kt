package com.hopa.app.studio

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.hopa.app.R
import com.hopa.capabilities.creative.CreativeEngine
import com.hopa.capabilities.creative.CreativeStyle
import java.io.File
import kotlinx.coroutines.launch

/**
 * The camera studio: one object in, one clean square shot out.
 *
 * Dark on purpose — a photo tool should not compete with the photo — with the
 * brand's warm ink and a single accent for the one action that matters.
 */
class CameraStudioActivity : ComponentActivity() {
    private val engine by lazy { CreativeEngine(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            StudioScreen(
                clean = { uri, style -> engine.clean(uri, style) },
                onSave = { file -> save(file) },
                onShare = { file -> share(file) },
                onClose = { finish() },
            )
        }
    }

    /** Writes the render into Pictures/HOPA so the gallery sees it at once. */
    private fun save(file: File): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "hopa-${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HOPA")
            }
        }
        val target = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return false
        return runCatching {
            contentResolver.openOutputStream(target)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } != null
        }.getOrDefault(false)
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
}

@Composable
private fun StudioScreen(
    clean: suspend (Uri, CreativeStyle) -> Result<File>,
    onSave: (File) -> Boolean,
    onShare: (File) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shotFile by remember { mutableStateOf<File?>(null) }
    var shot by remember { mutableStateOf<Uri?>(null) }
    var result by remember { mutableStateOf<File?>(null) }
    var style by remember { mutableStateOf(CreativeStyle.WHITE) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedNotice by remember { mutableStateOf<String?>(null) }
    var comparing by remember { mutableStateOf(false) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = shotFile
        if (ok && file != null) {
            shot = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            error = null
        }
    }

    fun startCapture() {
        val dir = File(context.cacheDir, "studio").apply { mkdirs() }
        val file = File(dir, "capture-${System.currentTimeMillis()}.jpg")
        shotFile = file
        val target = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        runCatching { camera.launch(target) }.onFailure { error = "Could not open the camera" }
    }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startCapture() else error = "Camera permission is off"
    }

    fun captureOrAsk() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.CAMERA,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) startCapture() else cameraPermission.launch(android.Manifest.permission.CAMERA)
    }

    val preview = result ?: shotFile

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .systemBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        // ── Top bar ─────────────────────────────────────────────────────────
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
            if (preview != null) {
                CircleButton(
                    onClick = {
                        result = null
                        shot = null
                        error = null
                    },
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reset", tint = Muted)
                }
            }
        }

        // ── Canvas ──────────────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(28.dp))
                .background(Card)
                .border(1.dp, Line, RoundedCornerShape(28.dp))
                .pointerInput(result) {
                    if (result != null) {
                        detectTapGestures(
                            onPress = {
                                comparing = true
                                tryAwaitRelease()
                                comparing = false
                            },
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                busy -> Busy(label = "Cleaning up", accent = Accent)
                preview != null && preview.exists() -> Crossfade(
                    targetState = result != null && !comparing,
                    animationSpec = tween(220),
                    label = "before-after",
                ) { finished ->
                    val file = if (finished) result else shotFile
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
                else -> EmptyCanvas()
            }
            if (result != null && preview != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Ink.copy(alpha = 0.55f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "Hold to compare",
                        color = Cream.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                    )
                }
            }
        }

        // ── Meta line ───────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val done = result
            Text(
                text = when {
                    done != null -> "${style.label()} · ${done.length() / 1024} KB"
                    shot != null -> "Ready to clean"
                    else -> "One object, one photo"
                },
                color = Muted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.weight(1f))
            Text("On this phone", color = Muted.copy(alpha = 0.7f), fontSize = 11.sp)
        }

        error?.let {
            Text(
                text = it,
                color = Color(0xFFFF8A80),
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
        savedNotice?.let {
            Text(
                text = it,
                color = Accent,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }

        // ── Styles ──────────────────────────────────────────────────────────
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

        Spacer(Modifier.weight(1f))

        // ── Actions ─────────────────────────────────────────────────────────
        if (result == null) {
            PrimaryPill(
                text = if (shot == null) "Take a photo" else "Create",
                enabled = !busy,
                onClick = {
                    val uri = shot
                    if (uri == null) {
                        captureOrAsk()
                    } else {
                        busy = true
                        error = null
                        savedNotice = null
                        scope.launch {
                            clean(uri, style)
                                .onSuccess { result = it }
                                .onFailure {
                                    error = it.message ?: "Could not clean this photo"
                                }
                            busy = false
                        }
                    }
                },
            )
        } else {
            val saved = result
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostPill(
                    text = "Save",
                    icon = Icons.Default.Save,
                    modifier = Modifier.weight(1f),
                ) {
                    if (saved != null && onSave(saved)) {
                        savedNotice = "Saved to Pictures/HOPA"
                    } else {
                        error = "Could not save"
                    }
                }
                GhostPill(
                    text = "Share",
                    icon = Icons.Default.Share,
                    modifier = Modifier.weight(1f),
                ) { saved?.let(onShare) }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun EmptyCanvas() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Image(
            painter = painterResource(R.drawable.hopa_mascot),
            contentDescription = null,
            modifier = Modifier.size(72.dp),
        )
        Text(
            text = "Point at one object\nand take the shot",
            color = Muted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun Busy(label: String, accent: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(
            color = accent,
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
                            Brush.verticalGradient(
                                listOf(Color(0xFFFBFAF8), Color(0xFFE0DED8)),
                            ),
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
private fun PrimaryPill(text: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(27.dp))
            .background(if (enabled) Accent else Card)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.PhotoCamera,
            contentDescription = null,
            tint = if (enabled) Ink else Muted,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = text,
            color = if (enabled) Ink else Muted,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 8.dp),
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
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

private fun File.asImage() =
    android.graphics.BitmapFactory.decodeFile(absolutePath).asImageBitmap()

private val Ink = Color(0xFF0E0D0B)
private val Card = Color(0xFF1A1815)
private val Line = Color(0xFF2A2723)
private val Cream = Color(0xFFF4F1E9)
private val Muted = Color(0xFF9B958B)
private val Accent = Color(0xFFFF8A4C)
