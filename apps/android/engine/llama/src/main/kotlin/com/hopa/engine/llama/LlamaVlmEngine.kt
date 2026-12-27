package com.hopa.engine.llama

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Lazy-loaded, CPU-only, in-process multimodal VLM engine (`llama.cpp` + `mtmd`).
 *
 * Lifecycle (locked design):
 * - No weights are loaded at startup or during Anchor/mmBERT steps.
 * - [complete] loads the GGUF + `mmproj` on the first fallback or `ParamExtractor` call.
 * - [release] frees the native handle immediately at turn end or escalation to Tier 3.
 * - Zero HTTP, zero loopback server, zero base64 encoding.
 */
class LlamaVlmEngine(
    private val modelPath: () -> String?,
    private val mmprojPath: () -> String?,
    private val contextTokens: Int = 4_096,
    private val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 6),
    private val imageMaxTokens: Int = DEFAULT_IMAGE_MAX_TOKENS,
    private val thermalStatus: () -> Int = { 0 },
) : Closeable {

    private val lock = Mutex()
    private val handleLock = Any()
    @Volatile
    private var handle: Long = 0L
    private var inFlight: Boolean = false
    private var releasePending: Boolean = false
    private var loadedModel: String = ""
    private var loadedMmproj: String = ""

    val isLoaded: Boolean get() = handle != 0L

    /** Stop an in-flight decode immediately (outside the mutex so stop reaches generation). */
    fun cancel() {
        if (libraryLoaded) nativeVlmCancel()
    }

    /**
     * Free the lazy-loaded VLM + mmproj weights safely. If a native decode is
     * currently in flight, cancels it and defers `nativeVlmFree` until the
     * decode unwinds so no use-after-free can occur.
     */
    fun release() {
        val toFree: Long = synchronized(handleLock) {
            if (inFlight) {
                releasePending = true
                0L
            } else {
                releasePending = false
                val current = handle
                handle = 0L
                loadedModel = ""
                loadedMmproj = ""
                current
            }
        }
        if (toFree != 0L) {
            nativeVlmFree(toFree)
        } else if (synchronized(handleLock) { releasePending }) {
            cancel()
        }
    }

    override fun close() = release()

    suspend fun complete(
        prompt: String,
        images: List<ByteArray> = emptyList(),
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        grammar: String = "",
        temperature: Float = 0.0f,
        topP: Float = 0.8f,
        topK: Int = 20,
        repeatPenalty: Float = 1.05f,
        onToken: ((String) -> Unit)? = null,
    ): String = withContext(Dispatchers.Default) {
        lock.withLock {
            if (thermalStatus() >= SEVERE_THERMAL_STATUS) {
                error("thermal_severe: device too hot for local VLM")
            }
            check(libraryLoaded) { "native library hopa_vlm is not loaded" }
            if (images.isNotEmpty()) {
                check(nativeHasVisionSupport()) { "native hopa_vlm built without mtmd vision support" }
            }
            val mPath = modelPath()?.takeIf { it.isNotBlank() }
                ?: error("no local VLM model configured")
            val vPath = mmprojPath().orEmpty()
            if (images.isNotEmpty() && vPath.isBlank()) {
                error("no mmproj vision projector configured for multimodal call")
            }
            ensureLoadedLocked(mPath, vPath)
            val activeHandle = synchronized(handleLock) {
                inFlight = true
                releasePending = false
                handle
            }
            check(activeHandle != 0L) { "local VLM released before decode started" }
            val sink = onToken?.let { cb -> TokenSink { piece -> cb(piece) } }
            try {
                nativeVlmComplete(
                    handle = activeHandle,
                    prompt = prompt,
                    images = images.toTypedArray(),
                    maxTokens = maxTokens,
                    grammar = grammar,
                    temperature = temperature,
                    topP = topP,
                    topK = topK,
                    repeatPenalty = repeatPenalty,
                    sink = sink,
                ) ?: error("native VLM inference failed")
            } finally {
                val deferredFree: Long = synchronized(handleLock) {
                    inFlight = false
                    if (releasePending) {
                        releasePending = false
                        val cur = handle
                        handle = 0L
                        loadedModel = ""
                        loadedMmproj = ""
                        cur
                    } else {
                        0L
                    }
                }
                if (deferredFree != 0L) nativeVlmFree(deferredFree)
            }
        }
    }

    private fun ensureLoadedLocked(mPath: String, vPath: String) {
        if (handle != 0L && loadedModel == mPath && loadedMmproj == vPath) return
        release()
        validateGguf(mPath)
        if (vPath.isNotBlank()) validateGguf(vPath)
        val ptr = nativeVlmLoad(mPath, vPath, contextTokens, threads, imageMaxTokens)
        check(ptr != 0L) { "failed to load local VLM ($mPath)" }
        handle = ptr
        loadedModel = mPath
        loadedMmproj = vPath
    }

    private fun validateGguf(path: String) {
        val file = File(path)
        require(file.isFile && file.length() >= MIN_GGUF_BYTES) { "invalid or missing GGUF: $path" }
        val magic = ByteArray(4)
        val read = file.inputStream().use { it.read(magic) }
        require(read == 4 && String(magic, Charsets.US_ASCII) == "GGUF") { "not a GGUF file: $path" }
    }

    private external fun nativeVlmLoad(
        modelPath: String,
        mmprojPath: String,
        contextTokens: Int,
        threads: Int,
        imageMaxTokens: Int,
    ): Long

    private external fun nativeVlmFree(handle: Long)

    private external fun nativeVlmCancel()

    private external fun nativeHasVisionSupport(): Boolean

    private external fun nativeVlmComplete(
        handle: Long,
        prompt: String,
        images: Array<ByteArray>,
        maxTokens: Int,
        grammar: String,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        sink: TokenSink?,
    ): String?

    companion object {
        const val DEFAULT_MAX_TOKENS = 512
        const val DEFAULT_IMAGE_MAX_TOKENS = 512
        private const val MIN_GGUF_BYTES = 1L * 1024 * 1024
        private const val SEVERE_THERMAL_STATUS = 3

        val libraryLoaded: Boolean = runCatching {
            System.loadLibrary("hopa_vlm")
        }.isSuccess
    }
}
