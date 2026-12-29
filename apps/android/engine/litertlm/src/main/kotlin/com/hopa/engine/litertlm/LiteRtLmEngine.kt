package com.hopa.engine.litertlm

import android.util.Base64
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.inference.local.LocalEngine
import com.hopa.inference.local.ModelNotLoaded
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs a LiteRT-LM model file (`.litertlm`) on the phone.
 *
 * GPU is tried first and CPU is the fallback, the same order the on-device
 * examples use. The context is small because HOPA sends one screen at a time;
 * a model file stays loaded until [release] or the app is trimmed.
 */
class LiteRtLmEngine(
    private val pathProvider: () -> String?,
    private val cacheDirProvider: () -> String,
    private val contextTokens: Int = 4_096,
) : LocalEngine {
    private val lock = Mutex()

    @Volatile
    private var engine: Engine? = null

    @Volatile
    private var loadedPath = ""

    @Volatile
    private var loadedBackend = ""

    @Volatile
    private var activeConversation: Conversation? = null

    @Volatile
    private var releasePending = false

    private val _tokens = MutableSharedFlow<String>(extraBufferCapacity = 128)
    val tokens: SharedFlow<String> = _tokens.asSharedFlow()

    fun cancel() {
        runCatching { activeConversation?.cancelProcess() }
    }

    fun release() {
        runCatching { activeConversation?.cancelProcess() }
        if (lock.tryLock()) {
            try {
                releaseLocked()
            } finally {
                lock.unlock()
            }
        } else {
            // A generation is using the native engine: let its owner close it
            // after the conversation finishes instead of racing on Main.
            releasePending = true
        }
    }

    private fun releaseLocked() {
        runCatching { engine?.close() }
        engine = null
        loadedPath = ""
        loadedBackend = ""
        activeConversation = null
    }

    override suspend fun complete(request: ModelRequest, grammar: String): ModelReply =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val path = pathProvider() ?: throw ModelNotLoaded(
                    "No on-device model is installed. Choose a model file in Settings first.",
                )
                validate(path)?.let { reason -> throw ModelNotLoaded(reason) }
                val loaded = ensureLoaded(path)
                val systemPrompt = request.messages
                    .filter { it.role.equals("system", ignoreCase = true) }
                    .joinToString("\n\n") { it.content }
                val userMessage = request.messages
                    .filterNot { it.role.equals("system", ignoreCase = true) }
                    .joinToString("\n\n") { "${it.role}: ${it.content}" }
                val started = System.currentTimeMillis()
                val conversation = loaded.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(systemPrompt),
                        samplerConfig = SamplerConfig(
                            topK = 1,
                            topP = 1.0,
                            temperature = 0.0,
                        ),
                    ),
                )
                activeConversation = conversation
                try {
                    val images = request.images.mapNotNull { encoded ->
                        runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
                    }
                    val reply = if (images.isEmpty()) {
                        conversation.sendMessage(userMessage)
                    } else {
                        conversation.sendMessage(
                            Contents.of(
                                listOf(Content.Text(userMessage)) +
                                    images.map { Content.ImageBytes(it) },
                            ),
                        )
                    }
                    val text = reply.contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString("") { it.text }
                    Log.i(
                        TAG,
                        "answered on $loadedBackend in ${System.currentTimeMillis() - started} ms",
                    )
                    if (text.isNotEmpty()) _tokens.tryEmit(text)
                    ModelReply(text = text)
                } finally {
                    activeConversation = null
                    runCatching { conversation.close() }
                    if (releasePending) {
                        releasePending = false
                        releaseLocked()
                    }
                }
            }
        }

    private fun validate(path: String): String? {
        val file = File(path)
        if (!file.isFile) return "The LiteRT-LM model file is missing. Download it again."
        if (!file.name.endsWith(".litertlm") && !file.name.endsWith(".task")) {
            return "This file is not a LiteRT-LM model. Choose a .litertlm file."
        }
        if (file.length() < MIN_MODEL_BYTES) {
            return "The LiteRT-LM model file is incomplete. Download it again."
        }
        return null
    }

    private fun ensureLoaded(path: String): Engine {
        engine?.let {
            if (loadedPath == path) return it else releaseLocked()
        }
        var lastError: Throwable? = null
        for (backend in listOf(Backend.GPU(), Backend.CPU())) {
            try {
                val candidate = Engine(
                    EngineConfig(
                        modelPath = path,
                        backend = backend,
                        maxNumTokens = contextTokens,
                        cacheDir = cacheDirProvider(),
                    ),
                )
                candidate.initialize()
                engine = candidate
                loadedPath = path
                loadedBackend = backend.name
                Log.i(TAG, "LiteRT-LM loaded on $loadedBackend")
                return candidate
            } catch (error: Throwable) {
                lastError = error
                Log.w(TAG, "LiteRT-LM backend failed: ${error.message}")
            }
        }
        throw ModelNotLoaded(
            "This LiteRT-LM model could not be loaded: ${lastError?.message ?: "no backend"}",
        )
    }

    private companion object {
        const val TAG = "LiteRtLmEngine"
        const val MIN_MODEL_BYTES = 1L * 1024 * 1024
    }
}
