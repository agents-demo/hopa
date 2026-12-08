package com.hopa.app.studio

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.hopa.capabilities.creative.CreativeEngine
import com.hopa.capabilities.creative.CreativeStyle
import java.io.File
import kotlinx.coroutines.launch

/**
 * The camera studio: one object in, one clean square shot out. A separate
 * activity because it is a place of its own — a full-screen preview, styles
 * and a result to keep — not a panel inside the conversation.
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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shotFile by remember { mutableStateOf<File?>(null) }
    var shot by remember { mutableStateOf<Uri?>(null) }
    var result by remember { mutableStateOf<File?>(null) }
    var style by remember { mutableStateOf(CreativeStyle.WHITE) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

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
        runCatching { camera.launch(target) }
            .onFailure { error = "Could not open the camera" }
    }

    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startCapture()
        } else {
            error = "Camera permission is off"
        }
    }

    fun captureOrAsk() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.CAMERA,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            startCapture()
        } else {
            cameraPermission.launch(android.Manifest.permission.CAMERA)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFFBFAF7))
            .systemBarsPadding()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Camera studio",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF1A1815),
            )
            Spacer(Modifier.weight(1f))
            if (result != null || shot != null) {
                Text(
                    text = "Reset",
                    fontSize = 13.sp,
                    color = Color(0xFF6B645B),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            result = null
                            shot = null
                            error = null
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFFF1EFE9))
                .border(1.dp, Color(0xFFE2DED4), RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val preview = result ?: shotFile
            when {
                busy -> CircularProgressIndicator(color = Color(0xFF1F6FEB))
                preview != null && preview.exists() -> Image(
                    bitmap = remember(preview) { preview.asImage() },
                    contentDescription = if (result != null) "Clean shot" else "Your photo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                )
                else -> Text(
                    text = "Point at one object and take a photo",
                    fontSize = 14.sp,
                    color = Color(0xFF8B8478),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }

        error?.let {
            Text(
                text = it,
                fontSize = 13.sp,
                color = Color(0xFFB3261E),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleChip("White", style == CreativeStyle.WHITE) { style = CreativeStyle.WHITE }
            StyleChip("Paper", style == CreativeStyle.PAPER) { style = CreativeStyle.PAPER }
            StyleChip("Gradient", style == CreativeStyle.GRADIENT) { style = CreativeStyle.GRADIENT }
            StyleChip("Clear", style == CreativeStyle.CLEAR) { style = CreativeStyle.CLEAR }
        }

        Spacer(Modifier.weight(1f))
        val saved = result
        if (saved == null) {
            Primary(
                text = if (shot == null) "Take a photo" else "Create",
                enabled = !busy,
            ) {
                val uri = shot
                if (uri == null) {
                    captureOrAsk()
                } else {
                    busy = true
                    error = null
                    scope.launch {
                        clean(uri, style)
                            .onSuccess { result = it }
                            .onFailure { error = it.message ?: "Could not clean this photo" }
                        busy = false
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Primary("Save", true, Modifier.weight(1f)) {
                    if (onSave(saved)) {
                        Toast.makeText(context, "Saved to Pictures/HOPA", Toast.LENGTH_SHORT).show()
                    } else {
                        error = "Could not save to Pictures/HOPA"
                    }
                }
                Primary("Share", true, Modifier.weight(1f)) { onShare(saved) }
            }
        }
    }
}

@Composable
private fun StyleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) Color(0xFF1F6FEB) else Color(0xFFF1EFE9))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = if (selected) Color.White else Color(0xFF4A453D),
        )
    }
}

@Composable
private fun Primary(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (enabled) Color(0xFF1F6FEB) else Color(0xFFD9D5CC))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
}

private fun File.asImage() =
    android.graphics.BitmapFactory.decodeFile(absolutePath).asImageBitmap()
