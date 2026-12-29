package com.hopa.app.di

import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.engine.litertlm.LiteRtLmEngine
import com.hopa.engine.llama.LlamaEngine
import com.hopa.inference.local.LocalEngine
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge

/**
 * Sends each on-device request to the engine that can read the active file:
 * `.litertlm` goes to LiteRT-LM (GPU first), `.gguf` goes to llama.cpp.
 * Only one engine stays loaded; switching releases the other model's memory.
 */
class RoutedLocalEngine(
    private val llama: LlamaEngine,
    private val litert: LiteRtLmEngine,
    private val fileProvider: () -> File?,
) : LocalEngine {
    val tokens: Flow<String> = merge(llama.tokens, litert.tokens)

    override suspend fun complete(request: ModelRequest, grammar: String): ModelReply {
        val file = fileProvider()
        val extension = file?.extension?.lowercase().orEmpty()
        if (extension == "litertlm" || extension == "task") {
            llama.release()
            return litert.complete(request, grammar)
        }
        litert.release()
        return llama.complete(request, grammar)
    }

    fun cancel() {
        runCatching { llama.cancel() }
        runCatching { litert.cancel() }
    }

    fun release() {
        runCatching { llama.release() }
        runCatching { litert.release() }
    }
}
