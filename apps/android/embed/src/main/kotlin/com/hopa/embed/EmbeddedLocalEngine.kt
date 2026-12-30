package com.hopa.embed

import com.hopa.contracts.model.ModelReply
import com.hopa.contracts.model.ModelRequest
import com.hopa.engine.litertlm.LiteRtLmEngine
import com.hopa.engine.llama.LlamaEngine
import com.hopa.inference.local.LocalEngine
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge

/**
 * Routes an on-device request to the runtime that reads the active file:
 * `.litertlm`/`.task` go to LiteRT-LM (GPU first), `.gguf` goes to llama.cpp.
 * Only one engine stays loaded; switching releases the other model's memory.
 */
internal class EmbeddedLocalEngine(
    private val llama: LlamaEngine,
    private val litert: LiteRtLmEngine,
    private val fileProvider: () -> File?,
) : LocalEngine {
    val tokens: Flow<String> = merge(llama.tokens, litert.tokens)

    override suspend fun complete(request: ModelRequest, grammar: String): ModelReply {
        val extension = fileProvider()?.extension?.lowercase().orEmpty()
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
