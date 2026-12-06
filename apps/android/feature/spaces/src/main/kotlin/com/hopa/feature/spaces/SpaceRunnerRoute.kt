package com.hopa.feature.spaces

import android.graphics.Color
import android.widget.Toast
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hopa.spaces.Space
import com.hopa.ui.component.HopaTopBar
import com.hopa.ui.theme.HopaColor
import java.io.ByteArrayInputStream

/** Full-screen runner: the Space owns the canvas, the native bar owns escape. */
@Composable
fun SpaceRunnerRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val viewModel: SpaceRunnerViewModel = hiltViewModel()
    val space by viewModel.space.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()

    when {
        loading -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = HopaColor.Primary)
        }

        space == null -> RunnerMessage(
            text = error ?: "This Space could not be opened.",
            onBack = onBack,
        )

        else -> SpaceRunnerScreen(
            space = requireNotNull(space),
            onBack = onBack,
            onShare = {
                if (!SpaceExporter.share(context, requireNotNull(space))) {
                    Toast.makeText(context, "No app can receive the export.", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}

@Composable
private fun SpaceRunnerScreen(space: Space, onBack: () -> Unit, onShare: () -> Unit) {
    var showInfo by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaTopBar {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = HopaColor.TextPrimary,
                    )
                }
                Text(
                    "HOPA",
                    fontSize = 16.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    color = HopaColor.TextPrimary,
                )
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = { showInfo = true }) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = "What HOPA built",
                        tint = HopaColor.TextSecondary,
                    )
                }
                IconButton(onClick = onShare) {
                    Icon(
                        Icons.Default.Share,
                        contentDescription = "Export",
                        tint = HopaColor.TextSecondary,
                    )
                }
            }
        },
    ) { padding ->
        SpaceWebView(
            html = space.html,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        )
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("What HOPA built") },
            text = { Text(space.prompt) },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun RunnerMessage(text: String, onBack: () -> Unit) {
    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaTopBar {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = HopaColor.TextPrimary,
                    )
                }
                Text("HOPA", fontSize = 16.sp, color = HopaColor.TextPrimary)
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = HopaColor.TextSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SpaceWebView(html: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val webView = remember {
        WebView.setWebContentsDebuggingEnabled(false)
        WebView(context).apply {
            // A generated page should paint its own background; this is only the
            // fallback while it loads or if a root gradient is not rendered.
            setBackgroundColor(Color.WHITE)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                setSupportMultipleWindows(false)
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                mediaPlaybackRequiresUserGesture = true
                setGeolocationEnabled(false)
            }
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val scheme = request?.url?.scheme
                    if (scheme == "http" || scheme == "https") {
                        return WebResourceResponse(
                            "text/plain",
                            "utf-8",
                            ByteArrayInputStream(ByteArray(0)),
                        )
                    }
                    return null
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean = true
            }
        }
    }

    LaunchedEffect(html) {
        webView.loadDataWithBaseURL(BASE_URL, html, "text/html", "utf-8", null)
    }

    AndroidView(
        factory = { webView },
        modifier = modifier,
    )

    DisposableEffect(Unit) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }
}

private const val BASE_URL = "https://space.local/"
