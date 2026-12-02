package com.hopa.capabilities.browser

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.os.Build
import android.view.ContextThemeWrapper
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.hopa.contracts.ports.BrowserPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * The phone-side [BrowserPort]: one off-screen [WebView] the agent can drive.
 *
 * The visible `feature/browser` screen is for the person. This one is for a
 * turn: navigate, read the page text, click a selector, type into a field. It
 * never attaches to a window, so no page flashes on the person's screen, and it
 * keeps its cookies only for the process.
 *
 * Every call runs on the main thread because WebView requires it; [mutex] keeps
 * two parallel runs from fighting over the same page. A failed load, a
 * certificate error or a missing element is an exception, never an empty string
 * that the model could read as success.
 */
class AndroidBrowser(
    context: Context,
    private val timeoutMillis: Long = 30_000,
) : BrowserPort {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var view: WebView? = null
    private var lastUrl: String = ""

    override suspend fun navigate(url: String): String = mutex.withLock {
        val target = BrowserUrl.check(url)
        withContext(Dispatchers.Main) {
            val web = ensureView()
            val loaded = CompletableDeferred<String>()
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (!loaded.isCompleted) loaded.complete(url)
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame && !loaded.isCompleted) {
                        loaded.completeExceptionally(
                            IllegalStateException("page failed: ${error.description}"),
                        )
                    }
                }

                override fun onReceivedSslError(
                    view: WebView,
                    handler: SslErrorHandler,
                    error: SslError,
                ) {
                    handler.cancel()
                    if (!loaded.isCompleted) {
                        loaded.completeExceptionally(
                            IllegalStateException("the page has a certificate error"),
                        )
                    }
                }
            }
            web.loadUrl(target)
            val finalUrl = try {
                withTimeout(timeoutMillis) { loaded.await() }
            } catch (timeout: TimeoutCancellationException) {
                web.stopLoading()
                throw IllegalStateException(
                    "the page did not finish loading in ${timeoutMillis / 1000} s",
                )
            }
            lastUrl = finalUrl
            finalUrl
        }
    }

    override suspend fun read(): String = mutex.withLock {
        withContext(Dispatchers.Main) {
            if (view == null) throw IllegalStateException("no page is open")
            BrowserScripts.cap(eval(BrowserScripts.READ))
        }
    }

    override suspend fun click(ref: String) = mutex.withLock {
        require(ref.isNotBlank()) { "a click needs a selector" }
        withContext(Dispatchers.Main) {
            if (view == null) throw IllegalStateException("no page is open")
            if (eval(BrowserScripts.click(ref)) != "ok") {
                throw IllegalStateException("no element matches $ref")
            }
        }
    }

    override suspend fun type(text: String, ref: String?) = mutex.withLock {
        withContext(Dispatchers.Main) {
            if (view == null) throw IllegalStateException("no page is open")
            val result = if (ref.isNullOrBlank()) {
                eval(BrowserScripts.typeActive(text))
            } else {
                eval(BrowserScripts.type(ref, text))
            }
            if (result != "ok") {
                throw IllegalStateException(
                    if (ref.isNullOrBlank()) {
                        "no field has focus; name a selector"
                    } else {
                        "no element matches $ref"
                    },
                )
            }
        }
    }

    /** The address the page ended on, after redirects. */
    fun currentUrl(): String = lastUrl

    /** Drop the page and its storage; safe to call from the main thread. */
    suspend fun close() = withContext(Dispatchers.Main) {
        view?.let { web ->
            web.stopLoading()
            web.destroy()
        }
        view = null
        lastUrl = ""
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureView(): WebView {
        view?.let { return it }
        // WebView reads the theme from its context; a plain application context
        // can crash on some devices, so give it the platform theme explicitly.
        val themed = ContextThemeWrapper(appContext, android.R.style.Theme_DeviceDefault_Light)
        val web = WebView(themed)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
        }
        web.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        web.webViewClient = WebViewClient()
        view = web
        return web
    }

    private suspend fun eval(script: String): String {
        val web = view ?: throw IllegalStateException("no page is open")
        return suspendCancellableCoroutine { continuation ->
            web.evaluateJavascript(script) { raw ->
                if (continuation.isActive) continuation.resume(decode(raw))
            }
        }
    }

    private fun decode(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null") {
            return ""
        }
        return runCatching {
            JSONTokener(trimmed).nextValue() as? String ?: trimmed
        }.getOrDefault(trimmed)
    }
}
